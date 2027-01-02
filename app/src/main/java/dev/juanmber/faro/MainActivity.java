package dev.juanmber.faro;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import com.google.zxing.WriterException;

import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int INK = 0xff10383e, MUTED = 0xff50666b, GREEN = 0xff00685d, MINT = 0xffd6f1e4;
    private static final int PICK = 42;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout body;
    private TextView status, network;
    private ScrollView scroll;
    private TransferServer displayed;
    private String previousState;
    private ClipData pending;
    private int tick;
    private final UpdateNotice notice = new UpdateNotice();
    private final ExecutorService updates = Executors.newSingleThreadExecutor();
    private boolean foreground;
    private LinearLayout banner;
    private UpdateClient.Release shown;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 35) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            }
            return insets;
        });
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        int side = Math.max(22, (getResources().getConfiguration().screenWidthDp - 500) / 2);
        body.setPadding(dp(side), dp(20), dp(side), dp(30));
        scroll.addView(body);
        setContentView(scroll);
        if (state != null) pending = state.getParcelable("pending");
        else receive(getIntent());
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putParcelable("pending", pending);
        super.onSaveInstanceState(state);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        receive(intent);
    }

    private void receive(Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) return;
        if (ShareService.server != null || ShareService.preparing) {
            toast("Finaliza el envío actual antes de compartir más archivos.");
            return;
        }
        try {
            pending = collect(intent);
            if (pending == null) toast("Selecciona un archivo guardado en el dispositivo.");
        } catch (RuntimeException badData) {
            pending = null;
            toast("No se pudo leer la selección.");
        }
        previousState = null;
    }

    private ClipData collect(Intent data) {
        Set<Uri> uris = new LinkedHashSet<>();
        if (data.getClipData() != null) {
            ClipData items = data.getClipData();
            for (int i = 0; i < items.getItemCount(); i++) uris.add(items.getItemAt(i).getUri());
        }
        if (Intent.ACTION_SEND_MULTIPLE.equals(data.getAction())) {
            List<Uri> extras = data.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (extras != null) uris.addAll(extras);
        } else if (Intent.ACTION_SEND.equals(data.getAction())) {
            uris.add(data.getParcelableExtra(Intent.EXTRA_STREAM));
        } else uris.add(data.getData());
        ClipData result = null;
        for (Uri uri : uris) {
            if (uri == null || !"content".equals(uri.getScheme())) continue;
            if (result == null) result = ClipData.newRawUri("Archivos", uri);
            else result.addItem(new ClipData.Item(uri));
        }
        return result;
    }

    private void pick() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(picker, PICK);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PICK && resultCode == RESULT_OK && data != null) {
            pending = collect(data);
            start();
        }
    }

    private void start() {
        if (pending == null) return;
        if (ShareService.wifi(this) == null) {
            toast("Conéctate a una Wi-Fi privada y vuelve a intentarlo.");
            return;
        }
        Intent service = new Intent(this, ShareService.class);
        service.setClipData(pending);
        service.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startForegroundService(service);
            pending = null;
            ShareService.error = null;
        } catch (RuntimeException e) {
            toast("No se pudo iniciar. Intenta elegir los archivos desde Faro.");
        }
    }

    private void stop() {
        Runnable finish = () -> stopService(new Intent(this, ShareService.class));
        if (displayed != null && displayed.active.get() > 0) {
            new AlertDialog.Builder(this).setTitle("¿Interrumpir la descarga?")
                    .setMessage("La descarga en curso se cancelará y el enlace dejará de funcionar.")
                    .setPositiveButton("Finalizar", (d, i) -> finish.run())
                    .setNegativeButton("Seguir enviando", null).show();
        } else finish.run();
    }

    @Override protected void onStart() { super.onStart(); refresh.run(); }
    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        notice.resume();
    }

    @Override protected void onPause() {
        foreground = false;
        super.onPause();
    }

    @Override protected void onStop() {
        ui.removeCallbacks(refresh);
        notice.leave();
        super.onStop();
    }

    @Override protected void onDestroy() {
        updates.shutdownNow();
        super.onDestroy();
    }

    private boolean idle() {
        return foreground && pending == null && !ShareService.preparing && ShareService.server == null;
    }

    private void refreshNotice() {
        if (!idle() || banner == null) return;
        if (notice.begin(SystemClock.elapsedRealtime())) {
            updates.execute(() -> {
                UpdateClient.Release found = null;
                try { found = UpdateClient.latest(); }
                catch (java.io.IOException | RuntimeException ignored) {
                    // Manual checks still report errors and allow retrying.
                }
                UpdateClient.Release result = found;
                ui.post(() -> notice.complete(result, BuildConfig.VERSION_NAME));
            });
        }
        UpdateClient.Release release = notice.visible();
        if (shown == release) return;
        shown = release;
        banner.removeAllViews();
        if (release == null) {
            banner.setVisibility(View.GONE);
            return;
        }
        banner.setVisibility(View.VISIBLE);
        TextView heading = text("Faro " + release.version + " disponible", 19, INK, true);
        heading.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        banner.addView(heading);
        TextView detail = text("Nueva versión · " + SharedFile.sizeText(release.size), 15, MUTED, false);
        detail.setPadding(0, dp(4), 0, dp(12));
        banner.addView(detail);
        banner.addView(makeButton("Instalar actualización", true, v -> {
            if (idle()) startActivity(new Intent(this, UpdateActivity.class)
                    .putExtra(UpdateActivity.REQUESTED_VERSION, release.version));
        }), -1, -2);
        banner.addView(makeButton("Más tarde", false, v -> {
            notice.dismiss();
            refreshNotice();
        }), -1, -2);
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            TransferServer current = ShareService.server;
            String state = current != null ? "active" : ShareService.preparing ? "preparing" :
                    "idle " + ShareService.error + (pending == null ? "" : pending.getItemCount());
            boolean changed = displayed != current || !state.equals(previousState);
            if (changed) {
                displayed = current;
                previousState = state;
                banner = null;
                shown = null;
                body.removeAllViews();
                boolean homeScreen = current == null && !ShareService.preparing && pending == null;
                body.setPadding(body.getPaddingLeft(), dp(20), body.getPaddingRight(), dp(homeScreen ? 18 : 30));
                scroll.scrollTo(0,0);
                body.setKeepScreenOn(current != null);
                if (current != null) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
                header();
                if (current != null) session(current);
                else if (ShareService.preparing) {
                    add(new ProgressBar(MainActivity.this), 48, 48, 60);
                    label("Preparando archivos…", 20, INK, true, 18);
                    button("Cancelar", false, v -> stop());
                } else home();
            }
            refreshNotice();
            if (changed || tick++ % 5 == 0) {
                boolean connected = ShareService.wifi(MainActivity.this) != null;
                network.setText(connected ? "●  Wi-Fi local" : "Sin Wi-Fi privada");
                network.setBackground(round(connected ? MINT : 0xffffe7ba, 24));
            }
            if (current != null) {
                String text = current.active.get() > 0 ? "Enviando · " + SharedFile.sizeText(current.bytes.get())
                        : current.status;
                if (!text.contentEquals(status.getText())) status.setText(text);
            }
            ui.postDelayed(this, 400);
        }
    };

    private void header() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.faro);
        row.addView(mark, dp(36), dp(36));
        row.addView(text("  Faro", 25, INK, true), new LinearLayout.LayoutParams(0,-2,1));
        network = text("", 13, INK, true);
        network.setPadding(dp(13),dp(8),dp(13),dp(8));
        row.addView(network);
        add(row, -1, -2, 0);
    }

    private void home() {
        if (pending == null) {
            banner = new LinearLayout(this);
            banner.setOrientation(LinearLayout.VERTICAL);
            banner.setPadding(dp(16), dp(16), dp(16), dp(2));
            banner.setBackground(round(MINT, 20));
            banner.setVisibility(View.GONE);
            add(banner, -1, -2, 18);
        }
        add(new CoastView(this), -1, 166, 26);
        label("Envía por Wi-Fi", 31, INK, true, 24);
        label("Conecta los dos dispositivos a la misma Wi-Fi. Elige tus archivos y escanea el QR desde otro Android o un iPad.", 17, MUTED, false, 10);
        if (ShareService.error != null) label(ShareService.error, 15, 0xff9b4324, true, 14);
        if (pending == null) {
            button("Elegir archivos", true, v -> pick());
            label("También puedes usar Compartir → Faro desde Fotos o Archivos.", 15, MUTED, false, 18);
        } else {
            button("Compartir " + SharedFile.countText(pending.getItemCount()), true, v -> start());
            button("Cancelar", false, v -> pending = null);
        }
        if (pending == null) {
            button("Buscar actualizaciones", false,
                    v -> startActivity(new Intent(this, UpdateActivity.class)));
        }
        label("Solo en redes de confianza", 15, INK, true, 26);
        label("El enlace es temporal. Quien tenga el enlace en tu red podrá descargar la selección. La conexión HTTP no está cifrada.", 14, MUTED, false, 5);
        if (pending == null) addStudioSeal();
    }

    private void addStudioSeal() {
        // Keep the focus outline outside the original 168 × 52 dp artwork.
        FrameLayout frame = new FrameLayout(this);
        int inset = dp(6);
        frame.setPadding(inset, inset, inset, inset);
        ImageButton studio = new ImageButton(this);
        studio.setBackground(null);
        studio.setImageResource(R.drawable.astravon);
        studio.setPadding(0, 0, 0, 0);
        studio.setScaleType(ImageView.ScaleType.FIT_CENTER);
        studio.setContentDescription("Visitar Astravon Studio en el navegador");
        studio.setFocusable(true);
        studio.setOnFocusChangeListener((v, focused) -> {
            GradientDrawable outline = round(Color.TRANSPARENT, 20);
            if (focused) outline.setStroke(dp(3), 0xff00694b);
            frame.setBackground(outline);
        });
        studio.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://astravonstudio.com/")));
            } catch (ActivityNotFoundException | SecurityException e) {
                toast("No hay navegador disponible");
            }
        });
        frame.addView(studio, dp(168), dp(52));
        add(frame, -2, -2, 18);
    }

    private void session(TransferServer current) {
        label("Escanea el QR", 27, INK, true, 22);
        label("Desde el otro Android o el iPad, apunta la cámara al QR y abre el enlace en el navegador.", 16, MUTED, false, 7);
        ImageView code = new ImageView(this);
        code.setContentDescription("Código QR de descarga. También puedes compartir o copiar el enlace.");
        code.setBackground(round(Color.WHITE, 20));
        try {
            int w = SessionQr.WIDTH;
            int[] pixels = SessionQr.pixels(current.url());
            code.setImageBitmap(Bitmap.createBitmap(pixels, w, w, Bitmap.Config.ARGB_8888));
            int size = Math.min(256, getResources().getConfiguration().screenWidthDp - 54);
            add(code, size, size, 14);
        } catch (WriterException error) {
            label(current.url(), 15, INK, false, 12).setTextIsSelectable(true);
        }
        status = label("", 16, GREEN, true, 12);
        status.setGravity(Gravity.CENTER);
        label("Se cierra tras 15 min sin actividad.", 14, MUTED, false, 3).setGravity(Gravity.CENTER);
        button("Finalizar envío", true, v -> stop());
        button("Compartir enlace", false, v -> shareLink(current));
        button("Copiar enlace", false, v -> {
            ClipData link = ClipData.newPlainText("Faro", current.url());
            if (Build.VERSION.SDK_INT >= 33) {
                PersistableBundle extras = new PersistableBundle();
                extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
                link.getDescription().setExtras(extras);
            }
            getSystemService(ClipboardManager.class).setPrimaryClip(link);
            if (Build.VERSION.SDK_INT < 33) toast("Enlace copiado");
        });
        List<SharedFile> files = ShareService.selection;
        label(SharedFile.countText(files.size()), 18, INK, true, 23);
        for (int i = 0; i < Math.min(10, files.size()); i++) {
            SharedFile f = files.get(i);
            label(f.name + "  ·  " + SharedFile.sizeText(f.size), 15, MUTED, false, 8);
        }
        if (files.size() > 10) label("Y " + (files.size()-10) + " más", 15, MUTED, false, 8);
    }

    private void shareLink(TransferServer current) {
        if (current != ShareService.server || current.expired()) {
            toast("La sesión ha terminado. Crea un nuevo envío.");
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, current.url());
        Intent chooser = Intent.createChooser(send, "Compartir enlace de Faro");
        chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, new ComponentName[]{getComponentName()});
        try {
            startActivity(chooser);
        } catch (ActivityNotFoundException e) {
            toast("Usa Copiar enlace para enviarlo al otro dispositivo.");
        }
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private void toast(String msg) { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); }
    private GradientDrawable round(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }
    private void add(View view, int width, int height, int margin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                width < 0 ? width : dp(width), height < 0 ? height : dp(height));
        p.topMargin = dp(margin);
        body.addView(view,p);
    }
    private TextView text(String value, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0,1.08f);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    private TextView label(String value, int sp, int color, boolean bold, int gap) {
        TextView t = text(value,sp,color,bold);
        add(t,-1,-2,gap);
        return t;
    }
    private void button(String value, boolean primary, View.OnClickListener action) {
        add(makeButton(value, primary, action), -1, -2, primary ? 21 : 10);
    }

    private Button makeButton(String value, boolean primary, View.OnClickListener action) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(value);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextSize(17);
        b.setTextColor(primary ? Color.WHITE : GREEN);
        b.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x3371e6bf),
                round(primary ? GREEN : MINT, 17), null));
        b.setMinHeight(dp(55));
        b.setOnClickListener(action);
        return b;
    }
}
