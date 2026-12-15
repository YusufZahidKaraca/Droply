package io.droply;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
public class Test {
  public static void main(String[] args) throws Exception {
    for (int length : new int[] {0, 1, 65536, 5000001}) {
      byte[] original = Wire.random(length), secret = Wire.random(32);
      ByteArrayOutputStream result = new ByteArrayOutputStream();
      try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
        FutureTask<Boolean> job = new FutureTask<>(() -> {
          try (Socket socket = server.accept()) {
            Wire.send(new DataInputStream(socket.getInputStream()),
                new DataOutputStream(socket.getOutputStream()), secret, "example.jpg", length,
                new ByteArrayInputStream(original), n -> {});
            return true;
          }
        });
        new Thread(job).start();
        try (Socket socket = new Socket(server.getInetAddress(), server.getLocalPort())) {
          Wire.receive(new DataInputStream(socket.getInputStream()),
              new DataOutputStream(socket.getOutputStream()), secret,
              new Wire.Sink() {
                public OutputStream open(String name, long size) {
                  if (!name.equals("example.jpg") || size != length)
                    throw new AssertionError();
                  return result;
                }
                public void commit() {}
              },
              n -> {});
        }
        job.get(5, TimeUnit.SECONDS);
        if (!Arrays.equals(original, result.toByteArray()))
          throw new AssertionError();
        System.out.println("Transfer OK " + length);
      }
    }
    byte[] key = Wire.random(32), nonce = Wire.random(4),
           data = Wire.crypt(1, key, nonce, 0, new byte[10], 10);
    data[0] ^= 1;
    try {
      Wire.crypt(2, key, nonce, 0, data, data.length);
      throw new AssertionError();
    } catch (javax.crypto.AEADBadTagException ok) {
      System.out.println("Tamper rejected");
    }
  }
}
