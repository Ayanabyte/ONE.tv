package tv.own.channelplus.lovestvprobe;

import one.tv.Report;

import android.content.Context;
import android.os.Process;
import android.util.Base64;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/* JADX INFO: loaded from: classes.dex */
public final class NativeSection {
    private static final String EXPECTED = "8abcdd1923118e2e97533cc071bafaa22f7c0198ea8768d3f3ea0331cabd9541";
    private static final String HBB_EXPECTED = "d33e4441a269f26abaae2229119506ff1f0d24972191f256e22a83c0e4758c75";
    private static final AtomicBoolean attempted = new AtomicBoolean();

    public static native String certificateStats();

    private static native int installCertificates(long j, long j2, byte[] bArr, int i);

    public static native String measure(long j);

    public static native long providerBase(long j);

    NativeSection() {
    }

    public static void prepareCertificates(Context context) throws Exception {
        if (Process.is64Bit()) throw new IOException("El puente requiere ARM32");
        LinkedHashMap<Long,String> engine = new LinkedHashMap<>();
        LinkedHashMap<Long,String> provider = new LinkedHashMap<>();
        ArrayList<String> lines = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/self/maps"))) {
            String line;
            while ((line = br.readLine()) != null) {
                lines.add(line);
                String[] f = line.trim().split("\\s+", 6);
                if (f.length != 6) continue;
                if (Long.parseLong(f[2], 16) != 0) continue;
                long base = Long.parseLong(f[0].split("-")[0], 16);
                String name = new File(f[5]).getName();
                if (name.equals("libhbbtv-server.so")) engine.put(base, f[5]);
                if (name.equals("libsitatv.so")) provider.put(base, f[5]);
            }
        }
        if (engine.isEmpty()) throw new IOException("Motor HbbTV no cargado");
        for (Long k : engine.keySet()) Report.add(context, "MOTOR mapeo 0x" + Long.toHexString(k) + " " + engine.get(k));
        if (engine.size() != 1) Report.add(context, "MOTOR: " + engine.size() + " mapeos; se usa el primero");
        Long key = engine.keySet().iterator().next();
        long hbb = key;
        verify(context, engine.get(key), HBB_EXPECTED);
        System.loadLibrary("sectionprobe");
        long provBase = providerBase(hbb);
        if (!provider.containsKey(provBase)) throw new IOException("Proveedor no verificado");
        verify(context, provider.get(provBase), EXPECTED);
        long link = hbb + 5781960;
        int prot = 0;
        for (String line : lines) {
            String[] f = line.trim().split("\\s+", 6);
            String[] range = f[0].split("-");
            if (link < Long.parseLong(range[0], 16) || hbb + 5781964 > Long.parseLong(range[1], 16)) continue;
            if (!f[1].equals("r--p") && !f[1].equals("rw-p")) throw new IOException("Proteccion del enlace inesperada");
            if (f.length != 6 || !f[5].equals(engine.get(key))) throw new IOException("Enlace fuera del motor verificado");
            prot = f[1].equals("r--p") ? 1 : 3;
        }
        if (prot == 0) throw new IOException("Enlace no mapeado");
        KeyStore ks = KeyStore.getInstance("AndroidCAStore");
        ks.load(null);
        ByteArrayOutputStream ca = new ByteArrayOutputStream();
        int count = 0;
        Enumeration<String> aliases = ks.aliases();
        while (aliases.hasMoreElements()) {
            String alias = aliases.nextElement();
            if (!alias.startsWith("system:")) continue;
            Certificate cert = ks.getCertificate(alias);
            if (!(cert instanceof X509Certificate)) continue;
            byte[] pem = ("-----BEGIN CERTIFICATE-----\n"
                + Base64.encodeToString(cert.getEncoded(), Base64.NO_WRAP)
                + "\n-----END CERTIFICATE-----\n").getBytes("US-ASCII");
            if (ca.size() > 2097152 - pem.length) throw new IOException("Almacen CA demasiado grande");
            ca.write(pem);
            count++;
        }
        if (count < 20) throw new IOException("Faltan autoridades del sistema Android");
        Report.add(context, "Puente CA: " + count + " autoridades del sistema Android.");
        int r = installCertificates(hbb, provBase, ca.toByteArray(), prot);
        if (r != 0) Report.add(context, "Puente CA: install devolvio " + r + "; se continua");
        else Report.add(context, "Puente de certificados instalado solo en este proceso.");
    }

    public static void run(final Context context) {
        if (attempted.compareAndSet(false, true)) {
            Report.add(context, "=== Diagnóstico directo del servicio de secciones (1.45) ===");
            new Thread(new Runnable() { // from class: tv.own.channelplus.lovestvprobe.NativeSection$$ExternalSyntheticLambda0
                @Override // java.lang.Runnable
                public final void run() {
                    NativeSectionReplacement.measure(context);
                }
            }, "section-diagnostic").start();
        }
    }

    private static void verify(Context context, String str, String str2) throws Exception {
        int i;
        if (str == null) {
            throw new IOException("Falta una biblioteca del motor en los mapas propios; sin transacciones");
        }
        MessageDigest messageDigest = MessageDigest.getInstance("SHA-256");
        Throwable th = null;
        try {
            FileInputStream fileInputStream = new FileInputStream(str);
            try {
                byte[] bArr = new byte[32768];
                while (true) {
                    int i2 = fileInputStream.read(bArr);
                    if (i2 == -1) {
                        break;
                    } else {
                        messageDigest.update(bArr, 0, i2);
                    }
                }
                fileInputStream.close();
                StringBuilder sb = new StringBuilder();
                for (byte b : messageDigest.digest()) {
                    sb.append(String.format(Locale.ROOT, "%02x", Integer.valueOf(b & 255)));
                }
                Report.add(context, "Biblioteca cargada: " + str + " · SHA256=" + ((Object) sb));
                if (str2.contentEquals(sb)) {
                    return;
                }
                throw new IOException("Biblioteca distinta a la analizada: " + str + ". Diagnóstico cancelado");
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
    }
}
