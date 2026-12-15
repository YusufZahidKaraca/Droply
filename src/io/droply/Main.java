package io.droply;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Camera;
import android.net.*;
import android.net.wifi.*;
import android.os.*;
import android.provider.*;
import android.view.*;
import android.widget.*;
import com.google.zxing.*;
import com.google.zxing.common.*;
import com.google.zxing.qrcode.*;
import java.io.*;
import java.net.*;
import java.util.*;
import org.json.JSONObject;

public class Main extends Activity {
  final int blue = 0xff334eff, ink = 0xff142044;
  LinearLayout box;
  TextView status;
  WifiManager wifi;
  ConnectivityManager cm;
  ConnectivityManager.NetworkCallback callback;
  WifiManager.LocalOnlyHotspotReservation ap;
  Camera camera;
  volatile Socket socket;
  volatile ServerSocket server;
  volatile boolean closed;
  String name;
  long size = -1, last;
  Uri source;
  boolean receiving, busy;
  Handler handler = new Handler(Looper.getMainLooper());
  int dp(int x) {
    return Math.round(x * getResources().getDisplayMetrics().density);
  }
  void add(View v, int height) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, height < 0 ? -2 : dp(height));
    p.topMargin = dp(14);
    box.addView(v, p);
  }
  TextView label(String value, int sp, int color) {
    TextView t = new TextView(this);
    t.setText(value);
    t.setTextSize(sp);
    t.setTextColor(color);
    t.setGravity(Gravity.CENTER);
    t.setMaxLines(4);
    t.setEllipsize(android.text.TextUtils.TruncateAt.END);
    if (sp >= 22)
      t.setTypeface(Typeface.DEFAULT_BOLD);
    add(t, -1);
    return t;
  }
  void button(String title, boolean primary, Runnable click) {
    Button b = new Button(this);
    b.setAllCaps(false);
    b.setText(title);
    b.setTextSize(17);
    b.setTextColor(primary ? Color.WHITE : blue);
    b.setTypeface(Typeface.DEFAULT_BOLD);
    GradientDrawable bg = new GradientDrawable();
    bg.setCornerRadius(dp(20));
    bg.setColor(primary ? blue : Color.WHITE);
    b.setBackground(bg);
    b.setOnClickListener(v -> click.run());
    add(b, 62);
  }
  void page(String title, String detail) {
    box.removeAllViews();
    label("Droply", 24, blue);
    label(title, 30, ink);
    status = label(detail, 16, 0xff506080);
  }
  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    wifi = getSystemService(WifiManager.class);
    cm = getSystemService(ConnectivityManager.class);
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    scroll.setBackgroundColor(0xffeff3ff);
    box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setGravity(Gravity.CENTER);
    box.setPadding(dp(24), dp(50), dp(24), dp(54));
    scroll.addView(box);
    setContentView(scroll);
    ImageView icon = new ImageView(this);
    icon.setImageResource(R.drawable.plane);
    add(icon, 94);
    label("Droply", 42, ink);
    label("Two phones, one QR code.\nNo internet required.", 18, 0xff526384);
    add(new View(this), 16);
    button("Send a file   ↗", true, () -> permissions(false));
    button("Scan to receive", false, () -> permissions(true));
    label("Turn on Wi-Fi on both phones.\nYou don't need to share a network.", 14, 0xff506080);
  }
  void permissions(boolean receive) {
    receiving = receive;
    ArrayList<String> list = new ArrayList<>();
    if (receive)
      list.add("android.permission.CAMERA");
    if (Build.VERSION.SDK_INT >= 33)
      list.add("android.permission.NEARBY_WIFI_DEVICES");
    if (receive || Build.VERSION.SDK_INT < 33) {
      list.add("android.permission.ACCESS_COARSE_LOCATION");
      list.add("android.permission.ACCESS_FINE_LOCATION");
    }
    list.removeIf(s -> checkSelfPermission(s) == PackageManager.PERMISSION_GRANTED);
    if (list.isEmpty())
      begin();
    else
      new AlertDialog.Builder(this)
          .setTitle("Connection permissions")
          .setMessage("Android may require nearby devices or precise location permission for "
                      + "Wi-Fi. Droply does not record your location."
              + (receive ? " The camera reads the QR code." : ""))
          .setPositiveButton(
              "Continue", (d, i) -> requestPermissions(list.toArray(new String[0]), 2))
          .setNegativeButton("Cancel", null)
          .show();
  }
  public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
    super.onRequestPermissionsResult(code, perms, results);
    for (String p : perms)
      if (checkSelfPermission(p) != 0) {
        toast("Enable the required permissions in app settings.");
        return;
      }
    if (results.length > 0)
      begin();
  }
  void toast(String s) {
    Toast.makeText(this, s, Toast.LENGTH_LONG).show();
  }
  void begin() {
    if (!wifi.isWifiEnabled()) {
      toast("Turn on Wi-Fi first.");
      return;
    }
    if ((receiving || Build.VERSION.SDK_INT < 33)
        && !getSystemService(android.location.LocationManager.class).isLocationEnabled()) {
      toast("Enable location services for Wi-Fi pairing.");
      return;
    }
    if (receiving)
      scan();
    else
      startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                 .setType("*/*")
                                 .addCategory(Intent.CATEGORY_OPENABLE),
          1);
  }
  public void onActivityResult(int code, int result, Intent data) {
    super.onActivityResult(code, result, data);
    if (result != RESULT_OK || data == null)
      return;
    source = data.getData();
    name = "File";
    try (Cursor c = getContentResolver().query(source,
             new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
      if (c != null && c.moveToFirst()) {
        if (!c.isNull(0))
          name = c.getString(0);
        if (!c.isNull(1))
          size = c.getLong(1);
      }
      startPage("Starting hotspot", name);
      wifi.startLocalOnlyHotspot(new WifiManager.LocalOnlyHotspotCallback() {
        public void onStarted(WifiManager.LocalOnlyHotspotReservation r) {
          if (closed) {
            r.close();
            return;
          }
          ap = r;
          new Thread(() -> send(r)).start();
        }
        public void onFailed(int reason) {
          fail(
              "Could not start hotspot (" + reason + "). Turn off personal hotspot and try again.");
        }
        public void onStopped() {
          fail("The temporary hotspot closed.");
        }
      }, handler);
    } catch (Exception e) {
      fail("Could not open the file or start the hotspot.");
    }
  }
  void startPage(String title, String info) {
    busy = true;
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    page(title, info);
    button("Cancel", false, this::reset);
  }
  void send(WifiManager.LocalOnlyHotspotReservation r) {
    try (ServerSocket listener = new ServerSocket(0)) {
      server = listener;
      if (closed)
        return;
      listener.setSoTimeout(180000);
      SoftApConfiguration config = r.getSoftApConfiguration();
      byte[] key = Wire.random(32);
      String data = new JSONObject()
                        .put("droply", 1)
                        .put("s", config.getSsid())
                        .put("p", config.getPassphrase())
                        .put("w", config.getSecurityType())
                        .put("port", listener.getLocalPort())
                        .put("k", android.util.Base64.encodeToString(key, 2))
                        .toString();
      BitMatrix bits = new QRCodeWriter().encode(data, BarcodeFormat.QR_CODE, 800, 800,
          Collections.singletonMap(EncodeHintType.CHARACTER_SET, "UTF-8"));
      Bitmap image = Bitmap.createBitmap(800, 800, Bitmap.Config.RGB_565);
      for (int y = 0; y < 800; y++)
        for (int x = 0; x < 800; x++)
          image.setPixel(x, y, bits.get(x, y) ? Color.BLACK : Color.WHITE);
      ui(() -> {
        page("Scan this code", name + "\nOpen Droply on the receiving phone.");
        ImageView v = new ImageView(this);
        v.setImageBitmap(image);
        add(v, 280);
        label("Valid for 3 minutes. Keep the screen on.", 14, ink);
        button("Cancel", false, this::reset);
      });
      try (Socket s = listener.accept();
          InputStream file = getContentResolver().openInputStream(source)) {
        socket = s;
        if (closed)
          return;
        s.setSoTimeout(30000);
        Wire.send(input(s), output(s), key, name, size, file, this::progress);
        done("Sent", "The other phone saved your file.");
      }
    } catch (Exception e) {
      fail("Transfer interrupted or code expired. Generate another code.");
    }
  }
  DataInputStream input(Socket s) throws IOException {
    return new DataInputStream(new BufferedInputStream(s.getInputStream()));
  }
  DataOutputStream output(Socket s) throws IOException {
    return new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
  }
  void ui(Runnable r) {
    runOnUiThread(() -> {
      if (!closed)
        r.run();
    });
  }
  void progress(long n) {
    long now = SystemClock.elapsedRealtime();
    if (now - last < 200)
      return;
    last = now;
    String msg = (size > 0 ? (n * 100 / size) + "%  ·  " : "")
        + android.text.format.Formatter.formatFileSize(this, n);
    ui(() -> {
      if (box.getChildCount() != 4 || !status.getText().toString().startsWith("Transfer"))
        startPage(receiving ? "Receiving" : "Sending", "");
      status.setText("Transfer  " + msg);
    });
  }
  boolean scanning;
  void scan() {
    scanning = true;
    startPage("Scan QR code", "Center the sender's code in the camera view.");
    SurfaceView view = new SurfaceView(this);
    add(view, 340);
    view.getHolder().addCallback(new SurfaceHolder.Callback() {
      public void surfaceCreated(SurfaceHolder h) {
        if (!scanning || closed)
          return;
        try {
          camera = Camera.open();
          camera.setDisplayOrientation(90);
          Camera.Parameters p = camera.getParameters();
          if (p.getSupportedFocusModes().contains("continuous-picture"))
            p.setFocusMode("continuous-picture");
          for (Camera.Size sz : p.getSupportedPreviewSizes())
            if (sz.width == 1280 && sz.height == 720)
              p.setPreviewSize(1280, 720);
          camera.setParameters(p);
          camera.setPreviewDisplay(h);
          camera.startPreview();
          nextFrame();
        } catch (Exception e) {
          fail("Could not start the camera. Check camera access.");
        }
      }
      public void surfaceChanged(SurfaceHolder h, int f, int w, int height) {}
      public void surfaceDestroyed(SurfaceHolder h) {
        releaseCamera();
      }
    });
  }
  void nextFrame() {
    if (camera == null || closed)
      return;
    camera.setOneShotPreviewCallback((bytes, cam) -> {
      Camera.Size sz = cam.getParameters().getPreviewSize();
      new Thread(() -> {
        try {
          PlanarYUVLuminanceSource src = new PlanarYUVLuminanceSource(
              bytes, sz.width, sz.height, 0, 0, sz.width, sz.height, false);
          String raw =
              new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(src))).getText();
          JSONObject json = new JSONObject(raw);
          if (json.getInt("droply") != 1)
            throw new IOException();
          ui(() -> {
            if (scanning) {
              scanning = false;
              releaseCamera();
              connect(json);
            }
          });
        } catch (Exception e) {
          handler.postDelayed(this::nextFrame, 150);
        }
      }).start();
    });
  }
  void releaseCamera() {
    if (camera != null) {
      camera.release();
      camera = null;
    }
  }
  void connect(JSONObject code) {
    try {
      String ssid = code.getString("s"), password = code.getString("p");
      int port = code.getInt("port");
      byte[] secret = android.util.Base64.decode(code.getString("k"), 2);
      if (secret.length != 32 || port < 1 || port > 65535)
        throw new IOException();
      startPage("Approve connection", "Join " + ssid + " when prompted. No internet required.");
      WifiNetworkSpecifier.Builder builder = new WifiNetworkSpecifier.Builder().setSsid(ssid);
      if (code.getInt("w") == SoftApConfiguration.SECURITY_TYPE_WPA3_SAE)
        builder.setWpa3Passphrase(password);
      else
        builder.setWpa2Passphrase(password);
      NetworkRequest req = new NetworkRequest.Builder()
                               .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                               .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                               .setNetworkSpecifier(builder.build())
                               .build();
      callback = new ConnectivityManager.NetworkCallback() {
        boolean started;
        public void onLinkPropertiesChanged(Network network, LinkProperties props) {
          if (started || closed)
            return;
          InetAddress gateway = props.getDhcpServerAddress();
          for (RouteInfo route : props.getRoutes())
            if (route.isDefaultRoute() && route.getGateway() instanceof Inet4Address)
              gateway = route.getGateway();
          if (gateway == null)
            return;
          started = true;
          InetAddress host = gateway;
          new Thread(() -> receive(network, host, port, secret)).start();
        }
        public void onUnavailable() {
          fail("Network unavailable. Move closer and scan a new code.");
        }
      };
      cm.requestNetwork(req, callback, 60000);
      handler.postDelayed(() -> {
        if (socket == null)
          fail("Connection timed out.");
      }, 75000);
    } catch (Exception e) {
      fail("Could not connect. Check the QR code and Wi-Fi permissions.");
    }
  }
  void receive(Network network, InetAddress host, int port, byte[] secret) {
    ContentResolver resolver = getContentResolver();
    Uri[] pending = {null};
    try (Socket s = network.getSocketFactory().createSocket()) {
      socket = s;
      if (closed)
        return;
      s.connect(new InetSocketAddress(host, port), 12000);
      s.setSoTimeout(30000);
      Wire.receive(input(s), output(s), secret, new Wire.Sink() {
        public OutputStream open(String original, long length) throws Exception {
          name = new File(original).getName().replaceAll("[\\p{Cntrl}\\p{Cf}]", "_");
          if (name.startsWith(".") || name.trim().isEmpty())
            name = "Droply_" + System.currentTimeMillis();
          size = length;
          ContentValues values = new ContentValues();
          values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
          values.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Droply/");
          values.put(MediaStore.MediaColumns.IS_PENDING, 1);
          String mime = URLConnection.guessContentTypeFromName(name);
          values.put(
              MediaStore.MediaColumns.MIME_TYPE, mime == null ? "application/octet-stream" : mime);
          pending[0] = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
          return resolver.openOutputStream(pending[0]);
        }
        public void commit() throws Exception {
          ContentValues values = new ContentValues();
          values.put(MediaStore.MediaColumns.IS_PENDING, 0);
          if (resolver.update(pending[0], values, null, null) != 1)
            throw new IOException();
          pending[0] = null;
        }
      }, this::progress);
      done("File received", name + "\nDownloads → Droply");
    } catch (Exception e) {
      fail("Could not save the file. Check storage and Wi-Fi.");
    } finally {
      if (pending[0] != null)
        try {
          resolver.delete(pending[0], null, null);
        } catch (Exception ignored) {
        }
    }
  }
  void done(String title, String detail) {
    ui(() -> {
      cleanup();
      page(title, detail);
      if (receiving && title.equals("File received"))
        button("Open downloads", true, () -> {
          try {
            startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));
          } catch (Exception e) {
            toast("Files → Downloads → Droply");
          }
        });
      button("Home", false, this::reset);
    });
  }
  void fail(String msg) {
    done("Try again", msg);
  }
  void cleanup() {
    closed = true;
    scanning = false;
    handler.removeCallbacksAndMessages(null);
    releaseCamera();
    try {
      if (socket != null)
        socket.close();
    } catch (Exception ignored) {
    }
    try {
      if (server != null)
        server.close();
    } catch (Exception ignored) {
    }
    if (ap != null) {
      ap.close();
      ap = null;
    }
    if (callback != null) {
      try {
        cm.unregisterNetworkCallback(callback);
      } catch (Exception ignored) {
      }
      callback = null;
    }
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
  }
  void reset() {
    cleanup();
    recreate();
  }
  public void onBackPressed() {
    if (busy)
      reset();
    else
      super.onBackPressed();
  }
  protected void onDestroy() {
    cleanup();
    super.onDestroy();
  }
}
