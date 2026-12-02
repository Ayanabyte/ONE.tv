package one.tv;

import android.app.Application;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Process;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/* JADX INFO: loaded from: classes.dex */
final class ExperimentalAuthorization {
    private static final String STOCK_APK_SHA = "d84372dcd33f56177beb43ff58aeee1121bf930100a7d82f25e38019b3dc83b5";
    private static final String STOCK_STRING_SHA = "1d0d3d9d21ab97f528cffbe55678b075317bc0e473f970321dcb463763b1a43b";

    interface Completion {
        void done(boolean z);
    }

    ExperimentalAuthorization() {
    }

    static void begin(final Context context, final Completion completion) {
        new Thread(new Runnable() { // from class: tv.own.channelplus.lovestvprobe.ExperimentalAuthorization$$ExternalSyntheticLambda0
            @Override // java.lang.Runnable
            public final void run() {
                ExperimentalAuthorization.lambda$0(context, completion);
            }
        }, "tvsdk-local-registration").start();
    }

    static /* synthetic */ void lambda$0(Context context, Completion completion) {
        String str = "comprobar identidad del proceso";
        boolean zEquals = false;
        Throwable th = null;
        try {
            int iMyUid = Process.myUid();
            String strProcessName = processName();
            Report.add(context, "Registro experimental TVSDK · paquete=" + context.getPackageName() + " · proceso=" + strProcessName + " · UID=" + iMyUid);
            if (!context.getPackageName().equals("one.tv") || iMyUid < 10000 || iMyUid != context.getApplicationInfo().uid) {
                throw new IOException("La prueba no está en su UID de aplicación normal");
            }
            if (strProcessName.equals("com.tcl.tv")) {
                ApplicationInfo applicationInfo = context.getPackageManager().getApplicationInfo("com.tcl.tv", 0);
                if (applicationInfo.uid == iMyUid) {
                    throw new IOException("UID no separado del original; prueba cancelada");
                }
                str = "verificar huella de la APK TCL";
                MessageDigest messageDigest = MessageDigest.getInstance("SHA-256");
                try {
                    FileInputStream fileInputStream = new FileInputStream(applicationInfo.sourceDir);
                    try {
                        byte[] bArr = new byte[32768];
                        while (true) {
                            int i = fileInputStream.read(bArr);
                            if (i == -1) {
                                break;
                            } else {
                                messageDigest.update(bArr, 0, i);
                            }
                        }
                        fileInputStream.close();
                        if (!STOCK_APK_SHA.equals(StockDexReader.hex(messageDigest.digest()))) {
                            throw new IOException("La APK TCL instalada no coincide con la analizada; sin registro");
                        }
                        Report.add(context, "APK TCL verificada por SHA256. Lectura local, sin modificarla ni copiar su autorización al informe.");
                        String authorization = readAuthorization(applicationInfo.sourceDir);
                        if (authorization == null) {
                            throw new IOException("No se encontró la cadena de autorización verificada");
                        }
                        Report.add(context, "Autorización localizada por huella; valor omitido. Solicitando systemAuthorized para el PID de esta prueba.");
                        Class<?> cls = Class.forName("com.tcl.tvmanager.TTvFunctionManager", true, context.getClassLoader());
                        zEquals = Boolean.TRUE.equals(cls.getMethod("systemAuthorized", String.class).invoke(cls.getMethod("getInstance", Context.class).invoke(null, context), authorization));
                        Report.add(context, "systemAuthorized devolvió " + zEquals + ". Esto no confirma todavía LOVEStv ni el permiso efectivo de secciones.");
                    } catch (Throwable th2) {
                        fileInputStream.close();
                        throw th2;
                    }
                } catch (Throwable th3) {
                    if (0 == 0) {
                        throw th3;
                    }
                    if (null != th3) {
                        th.addSuppressed(th3);
                    }
                    throw null;
                }
            } else {
                throw new IOException("El nombre del proceso experimental no coincide; sin registro");
            }
        } catch (Throwable th4) {
            th = th4;
            while ((th instanceof InvocationTargetException) && th.getCause() != null) {
                th = th.getCause();
            }
            Report.add(context, "Registro experimental detenido al " + str + " · " + th.getClass().getSimpleName() + ". No se iniciará HbbTV.");
        }
        completion.done(zEquals);
    }

    private static String processName() throws IOException {
        if (Build.VERSION.SDK_INT >= 28) {
            return Application.getProcessName();
        }
        Throwable th = null;
        try {
            FileInputStream fileInputStream = new FileInputStream("/proc/self/cmdline");
            try {
                ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
                while (true) {
                    int i = fileInputStream.read();
                    if (i <= 0 || byteArrayOutputStream.size() >= 256) {
                        break;
                    }
                    byteArrayOutputStream.write(i);
                }
                return byteArrayOutputStream.toString("UTF-8");
            } finally {
                fileInputStream.close();
            }
        } catch (Throwable th2) {
            if (0 == 0) {
                throw th2;
            }
            if (null == th2) {
                throw null;
            }
            th.addSuppressed(th2);
            throw null;
        }
    }

    /* JADX WARN: Code duplicated, block: B:43:0x0090 A[DONT_INVERT] */
    /* JADX WARN: Code duplicated, block: B:44:0x0092 A[Catch: all -> 0x009f, TRY_ENTER, TryCatch #3 {all -> 0x009f, blocks: (B:4:0x0006, B:5:0x000c, B:9:0x0016, B:12:0x0029, B:14:0x002f, B:16:0x0039, B:18:0x0044, B:27:0x005e, B:44:0x0092, B:46:0x0096, B:47:0x0097, B:48:0x009e, B:19:0x0049, B:26:0x005b, B:39:0x0089, B:40:0x008c, B:21:0x0050, B:22:0x0052, B:31:0x0070, B:33:0x0079, B:34:0x007d, B:35:0x0084), top: B:64:0x0006, outer: #1, inners: #2 }] */
    /* JADX WARN: Code duplicated, block: B:78:? A[RETURN, SYNTHETIC] */
    /* JADX WARN: Multi-variable type inference failed */
    /* JADX WARN: Type inference failed for: r0v0 */
    /* JADX WARN: Type inference failed for: r0v1, types: [java.lang.Throwable] */
    /* JADX WARN: Type inference failed for: r0v10 */
    /* JADX WARN: Type inference failed for: r0v11 */
    /* JADX WARN: Type inference failed for: r0v4, types: [java.lang.Throwable] */
    /* JADX WARN: Type inference failed for: r0v5, types: [java.lang.Throwable] */
    /* JADX WARN: Type inference failed for: r0v6, types: [java.lang.String] */
    /* JADX WARN: Type inference failed for: r0v7 */
    /* JADX WARN: Type inference failed for: r0v8 */
    /* JADX WARN: Type inference failed for: r0v9 */
    /* JADX WARN: Type inference failed for: r10v2, types: [java.lang.Throwable] */
    /* JADX WARN: Type inference failed for: r10v7, types: [java.lang.Throwable] */
    /* JADX WARN: Type inference failed for: r10v8, types: [java.lang.Throwable] */
    private static String readAuthorization(String apk) throws Exception {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(apk)) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zip.entries();
            int count = 0;
            while (entries.hasMoreElements()) {
                java.util.zip.ZipEntry entry = entries.nextElement();
                if (!entry.getName().matches("classes[0-9]*\\.dex")) continue;
                if (++count > 32 || entry.getSize() < 112 || entry.getSize() > 67108864)
                    throw new IOException("DEX fuera de limites");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                try (InputStream in = zip.getInputStream(entry)) {
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (out.size() > 67108864 - n) throw new IOException("DEX demasiado grande");
                        out.write(buf, 0, n);
                    }
                }
                String found = StockDexReader.find(out.toByteArray(), STOCK_STRING_SHA, 372);
                if (found != null) return found;
            }
        }
        return null;
    }
}
