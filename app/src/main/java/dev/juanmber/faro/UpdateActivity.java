package dev.juanmber.faro;

import android.app.Activity;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import androidx.core.content.FileProvider;

import java.io.*;
import java.util.Arrays;
import java.util.concurrent.*;
import static dev.juanmber.faro.UpdateClient.Release;

public final class UpdateActivity extends Activity {
    static final String REQUESTED_VERSION = "requestedVersion";
    private static final int SETTINGS = 51;
    private static final int GREEN = 0xff00685d;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView title, message;
    private ProgressBar progress;
    private Button action, cancel;
    private PackageInfo installed;
    private Release update;
    private File ready;
    private boolean resumed;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        createDialog();
        try {
            installed = getPackageManager().getPackageInfo(getPackageName(), signatureFlags());
        } catch (PackageManager.NameNotFoundException e) {
            finish();
            return;
        }
        check();
    }

    private void check() {
        show("Faro " + installed.versionName, "Buscando actualizaciones…", null, null);
        progress.setIndeterminate(true);
        progress.setVisibility(View.VISIBLE);
        worker.execute(() -> {
            try {
                Release release = UpdateClient.latest();
                if (UpdateClient.newer(release.version, installed.versionName)) {
                    ui.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        update = release;
                        String requested = getIntent().getStringExtra(REQUESTED_VERSION);
                        getIntent().removeExtra(REQUESTED_VERSION);
                        if (resumed && release.version.equals(requested)
                                && getPackageManager().canRequestPackageInstalls()) download();
                        else offer();
                    });
                } else {
                    ui.post(() -> show("Faro está al día", "Tienes la versión " + installed.versionName
                            + ". No hay actualizaciones pendientes.", null, null));
                }
            } catch (IOException | RuntimeException e) {
                ui.post(() -> show("No se pudo consultar", "Comprueba tu conexión a Internet o vuelve a intentarlo más tarde.",
                        "Reintentar", this::check));
            }
        });
    }

    private void offer() {
        String changes = "Versión instalada · " + installed.versionName + "\nDescarga · " + SharedFile.sizeText(update.size);
        if (!getPackageManager().canRequestPackageInstalls()) {
            show("Faro " + update.version + " disponible", changes
                    + "\n\nPara actualizar, permite que Faro instale aplicaciones y vuelve aquí. Android te pedirá confirmar la instalación.",
                    "Abrir ajustes", () -> {
                        try {
                            startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + getPackageName())), SETTINGS);
                        } catch (ActivityNotFoundException | SecurityException e) {
                            show("Abre los ajustes de Android",
                                    "Busca «Instalar aplicaciones desconocidas», selecciona Faro y activa el permiso.",
                                    "Comprobar permiso", this::offer);
                        }
                    });
        } else {
            show("Faro " + update.version + " disponible", changes
                    + "\n\nAndroid te pedirá confirmar la instalación.", "Descargar e instalar", this::download);
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == SETTINGS && update != null) offer();
    }

    private void download() {
        if (!getPackageManager().canRequestPackageInstalls()) { offer(); return; }
        show("Descargando Faro " + update.version, "0 %", null, null);
        progress.setIndeterminate(false);
        progress.setProgress(0);
        progress.setVisibility(View.VISIBLE);
        worker.execute(() -> {
            File apk = null;
            try {
                File dir = new File(getCacheDir(), "updates");
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
                File[] old = dir.listFiles();
                if (old != null) for (File file : old) {
                    if (file.lastModified() < System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1))
                        file.delete();
                }
                apk = File.createTempFile("Faro-", ".apk", dir);
                UpdateClient.download(update, apk, p -> ui.post(() -> {
                    progress.setProgress(p);
                    message.setText(p == 100 ? "Verificando firma…" : p + " %");
                }));
                verify(apk);
                File verified = apk;
                ui.post(() -> {
                    if (isFinishing() || isDestroyed()) { verified.delete(); return; }
                    ready = verified;
                    if (resumed) install();
                    else show("Descarga verificada", "Faro " + update.version + " está listo.",
                            "Instalar", this::install);
                });
            } catch (IOException | RuntimeException e) {
                if (apk != null) apk.delete();
                if (e instanceof SecurityException) {
                    ui.post(() -> show("Actualización rechazada",
                            "No se pudo verificar que el archivo sea una actualización auténtica de Faro. Se ha cancelado la instalación.",
                            null, null));
                } else {
                    ui.post(() -> show("Descarga interrumpida",
                            "Comprueba la conexión y el espacio disponible.", "Reintentar", this::download));
                }
            }
        });
    }

    private static int signatureFlags() {
        return Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
    }

    private static Signature[] signers(PackageInfo info) {
        if (Build.VERSION.SDK_INT < 28) return info.signatures;
        return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
    }

    private static long code(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private void verify(File apk) {
        PackageInfo candidate = getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), signatureFlags());
        Signature[] original = signers(installed);
        if (candidate == null || !installed.packageName.equals(candidate.packageName)
                || !update.version.equals(candidate.versionName) || code(candidate) <= code(installed)
                || original == null || original.length == 0 || !Arrays.equals(original, signers(candidate))) {
            throw new SecurityException("Invalid package");
        }
    }

    private void install() {
        if (ShareService.server != null || ShareService.preparing) {
            show("Hay un envío en curso", "Finaliza el envío antes de actualizar Faro.", null, null);
            return;
        }
        if (!getPackageManager().canRequestPackageInstalls()) { offer(); return; }
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".updates", ready);
            Intent install = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(install);
            finish();
        } catch (ActivityNotFoundException | SecurityException | IllegalArgumentException e) {
            show("Instalación no disponible", "Comprueba que Android permite instalar aplicaciones desde Faro.",
                    "Reintentar", this::install);
        }
    }

    @Override protected void onResume() { super.onResume(); resumed = true; }
    @Override protected void onPause() { resumed = false; super.onPause(); }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void show(String heading, String detail, String label, Runnable next) {
        title.setText(heading);
        message.setText(detail);
        action.setText(label);
        action.setVisibility(next == null ? View.GONE : View.VISIBLE);
        action.setOnClickListener(v -> { if (next != null) next.run(); });
        progress.setVisibility(View.GONE);
        cancel.setText(next == null ? "Cerrar" : "Ahora no");
    }

    private void createDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int space = Math.round(20 * getResources().getDisplayMetrics().density);
        box.setPadding(space, space, space, space / 2);
        box.setBackgroundColor(0xfff5f7f2);
        title = new TextView(this);
        title.setTextColor(0xff10383e);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(title);
        message = new TextView(this);
        message.setTextColor(0xff50666b);
        message.setTextSize(16);
        message.setPadding(0, space / 2, 0, space);
        box.addView(message);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        box.addView(progress, -1, -2);
        action = new Button(this);
        action.setAllCaps(false);
        action.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(GREEN);
        bg.setCornerRadius(space * .75f);
        action.setBackground(bg);
        box.addView(action, -1, -2);
        cancel = new Button(this, null, android.R.attr.borderlessButtonStyle);
        cancel.setAllCaps(false);
        cancel.setTextColor(GREEN);
        cancel.setOnClickListener(v -> finish());
        box.addView(cancel, -1, -2);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);
    }
}
