package dev.juanmber.faro;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.*;
import android.os.*;
import android.provider.OpenableColumns;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class ShareService extends Service {
    private static final String CHANNEL = "transfer";
    private static final String STOP = "dev.juanmber.faro.STOP";
    static volatile TransferServer server;
    static volatile List<SharedFile> selection = Collections.emptyList();
    static volatile String error;
    static volatile boolean preparing;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private PowerManager.WakeLock wake;
    private Inet4Address bound;
    private int generation;

    static Inet4Address wifi(Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue;
            LinkProperties props = manager.getLinkProperties(network);
            if (props == null) continue;
            for (LinkAddress link : props.getLinkAddresses()) {
                InetAddress a = link.getAddress();
                if (a instanceof Inet4Address && a.isSiteLocalAddress()) return (Inet4Address)a;
            }
        }
        return null;
    }

    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Transferencias", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
            new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
            new Intent(this, ShareService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.notify)
            .setContentTitle("Faro · Sesión activa").setContentText("Toca para ver el código QR")
            .setContentIntent(open).setOngoing(true)
            .addAction(new Notification.Action.Builder(null, "Finalizar", stop).build()).build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (server != null || preparing) return START_NOT_STICKY;
        error = null;
        preparing = true;
        startForeground(1, notification());
        bound = wifi(this);
        if (bound == null) {
            fail("Conecta ambos dispositivos a la misma Wi-Fi con IPv4 privada.");
            return START_NOT_STICKY;
        }
        int id = ++generation;
        Inet4Address address = bound;
        ClipData data = intent.getClipData();
        worker.execute(() -> {
            try {
                List<SharedFile> files = new ArrayList<>();
                for (int i = 0; i < data.getItemCount(); i++)
                    files.add(describe(data.getItemAt(i).getUri(), i + 1));
                StringBuilder template = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(
                        getAssets().open("index.html"), UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) template.append(line).append('\n');
                }
                TransferServer ready = new TransferServer(address, files, template.toString());
                main.post(() -> {
                    if (generation != id) { ready.close(); return; }
                    selection = files;
                    server = ready;
                    preparing = false;
                    monitor.run();
                });
            } catch (IOException | RuntimeException e) {
                main.post(() -> {
                    if (generation == id) fail("No se pudo preparar el envío. Prueba con archivos guardados en el móvil.");
                });
            }
        });
        return START_NOT_STICKY;
    }

    private SharedFile describe(Uri uri, int number) throws IOException {
        if (!"content".equals(uri.getScheme())) throw new IOException();
        ContentResolver resolver = getContentResolver();
        String name = "Archivo " + number;
        long size = -1;
        try (Cursor c = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int s = c.getColumnIndex(OpenableColumns.SIZE);
                if (n >= 0 && !c.isNull(n)) name = c.getString(n);
                if (s >= 0 && !c.isNull(s)) size = c.getLong(s);
            }
        } catch (IllegalArgumentException ignored) {
            // Some document providers expose a stream without metadata.
        }
        return new SharedFile(name, size, () -> {
            InputStream in = resolver.openInputStream(uri);
            if (in == null) throw new FileNotFoundException();
            return in;
        });
    }

    private final Runnable monitor = new Runnable() {
        @Override public void run() {
            TransferServer current = server;
            if (current == null) return;
            if (!bound.equals(wifi(ShareService.this))) {
                fail("La Wi-Fi ha cambiado. Crea una nueva sesión.");
            } else if (current.expired()) {
                fail("La sesión ha caducado por inactividad.");
            } else {
                if (current.active.get() > 0) {
                    if (wake == null) wake = getSystemService(PowerManager.class)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Faro:download");
                    if (!wake.isHeld()) wake.acquire(20 * 60 * 1000L);
                } else releaseWakeLock();
                main.postDelayed(this, 2000);
            }
        }
    };

    private void fail(String reason) {
        error = reason;
        stopSelf();
    }

    private void releaseWakeLock() {
        if (wake != null && wake.isHeld()) wake.release();
    }

    @Override public void onTimeout(int startId, int fgsType) {
        fail("Android ha finalizado el servicio en segundo plano.");
    }

    @Override public void onDestroy() {
        generation++;
        main.removeCallbacks(monitor);
        worker.shutdownNow();
        if (server != null) server.close();
        server = null;
        selection = Collections.emptyList();
        preparing = false;
        releaseWakeLock();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
