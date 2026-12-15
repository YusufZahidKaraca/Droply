package io.droply;
import java.io.*;
import java.security.*;
import java.util.function.LongConsumer;
import javax.crypto.*;
import javax.crypto.spec.*;

final class Wire {
  static byte[] random(int n) {
    byte[] b = new byte[n];
    new SecureRandom().nextBytes(b);
    return b;
  }
  static byte[] proof(byte[] secret, byte[] challenge) throws Exception {
    Mac m = Mac.getInstance("HmacSHA256");
    m.init(new SecretKeySpec(secret, "HmacSHA256"));
    return m.doFinal(challenge);
  }
  static byte[] derive(byte[] secret, byte[] challenge) throws Exception {
    return proof(secret, java.util.Arrays.copyOf(challenge, 33));
  }
  static byte[] crypt(int mode, byte[] key, byte[] nonce, long index, byte[] bytes, int len)
      throws Exception {
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    byte[] iv = java.nio.ByteBuffer.allocate(12).put(nonce).putLong(index).array();
    c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
    return c.doFinal(bytes, 0, len);
  }
  static void send(DataInputStream in, DataOutputStream out, byte[] secret, String name, long size,
      InputStream file, LongConsumer progress) throws Exception {
    byte[] challenge = random(32), answer = new byte[32];
    out.write(challenge);
    out.flush();
    in.readFully(answer);
    if (!MessageDigest.isEqual(answer, proof(secret, challenge)))
      throw new IOException();
    byte[] key = derive(secret, challenge), nonce = random(4);
    out.write(nonce);
    ByteArrayOutputStream meta = new ByteArrayOutputStream();
    DataOutputStream header = new DataOutputStream(meta);
    header.writeUTF(name);
    header.writeLong(size);
    byte[] block = crypt(1, key, nonce, 0, meta.toByteArray(), meta.size());
    out.writeInt(block.length);
    out.write(block);
    byte[] buf = new byte[65536];
    long index = 1, total = 0;
    while (true) {
      int n = file.read(buf);
      if (n == 0)
        continue;
      if (n < 0)
        n = 0;
      block = crypt(1, key, nonce, index++, buf, n);
      out.writeInt(block.length);
      out.write(block);
      if (n == 0)
        break;
      total += n;
      progress.accept(total);
    }
    out.flush();
    byte[] ack = new byte[32];
    in.readFully(ack);
    if (!MessageDigest.isEqual(ack, proof(key, challenge)))
      throw new IOException();
  }
  interface Sink {
    OutputStream open(String name, long size) throws Exception;
    void commit() throws Exception;
  }
  static byte[] read(DataInputStream in, byte[] key, byte[] nonce, long index) throws Exception {
    int len = in.readInt();
    if (len < 16 || len > 65552)
      throw new IOException();
    byte[] data = new byte[len];
    in.readFully(data);
    return crypt(2, key, nonce, index, data, len);
  }
  static void receive(DataInputStream in, DataOutputStream out, byte[] secret, Sink sink,
      LongConsumer progress) throws Exception {
    byte[] challenge = new byte[32], nonce = new byte[4];
    in.readFully(challenge);
    byte[] answer = proof(secret, challenge);
    out.write(answer);
    out.flush();
    byte[] key = derive(secret, challenge);
    in.readFully(nonce);
    DataInputStream header = new DataInputStream(new ByteArrayInputStream(read(in, key, nonce, 0)));
    String name = header.readUTF();
    long size = header.readLong(), total = 0;
    try (OutputStream file = sink.open(name, size)) {
      for (long i = 1;; i++) {
        byte[] data = read(in, key, nonce, i);
        if (data.length == 0)
          break;
        file.write(data);
        total += data.length;
        progress.accept(total);
      }
      if (size >= 0 && size != total)
        throw new IOException();
    }
    sink.commit();
    out.write(proof(key, challenge));
    out.flush();
  }
}
