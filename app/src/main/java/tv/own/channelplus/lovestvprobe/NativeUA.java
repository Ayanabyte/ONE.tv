package tv.own.channelplus.lovestvprobe;

import one.tv.Report;

import android.content.Context;
import android.os.Build;
import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.security.MessageDigest;

/* JADX INFO: loaded from: classes.dex */
public final class NativeUA {
    private static boolean ready;

    private static native int install(long j, int i);

    private static native String stats();

    NativeUA() {
    }

    public static void prepare(Context context) {
        try {
            if (Build.VERSION.SDK_INT != 30 || !Build.FINGERPRINT.startsWith("TCL/G07_4K_GB_NF/G07:11/"))
                throw new IOException("Dispositivo distinto del G07 verificado");
            String path = null;
            long base = 0;
            try (BufferedReader br = new BufferedReader(new FileReader("/proc/self/maps"))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String[] f = line.trim().split("\\s+", 6);
                    if (f.length != 6 || !f[5].endsWith("/libhbbtv-server.so")) continue;
                    if (Long.parseLong(f[2], 16) != 0) continue;
                    long b = Long.parseLong(f[0].split("-")[0], 16);
                    if (base != 0 && base != b) throw new IOException("Motor ambiguo");
                    path = f[5];
                    base = b;
                }
            }
            if (base == 0 || path == null) throw new IOException("Motor no cargado");
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (FileInputStream in = new FileInputStream(path)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b & 255));
            if (!sb.toString().equals("d33e4441a269f26abaae2229119506ff1f0d24972191f256e22a83c0e4758c75"))
                throw new IOException("Huella del motor distinta");
            long target = base + 5782756;
            int prot = 0;
            try (BufferedReader br = new BufferedReader(new FileReader("/proc/self/maps"))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String[] f = line.trim().split("\\s+", 6);
                    if (f.length != 6) continue;
                    String[] r = f[0].split("-");
                    long lo = Long.parseLong(r[0], 16), hi = Long.parseLong(r[1], 16);
                    if (target >= lo && base + 5782760 <= hi && path.equals(f[5])) {
                        prot = (f[1].charAt(2) == 'x' ? 4 : 0) | (f[1].charAt(0) == 'r' ? 1 : 0) | (f[1].charAt(1) == 'w' ? 2 : 0);
                        break;
                    }
                }
            }
            if (prot == 0) throw new IOException("Importacion fuera del motor");
            System.loadLibrary("uaprofile");
            int r = install(base, prot);
            Report.add(context, "UA 1.45: instalacion antes de init=" + r);
            ready = r >= 0;
            if (r < 0) throw new IOException("Instalacion UA rechazada: " + r);
        } catch (Throwable t) {
            Report.add(context, "UA 1.45: sin sustitucion: " + android.util.Log.getStackTraceString(t));
        }
    }

    public static void report(Context context) {
        if (ready) {
            Report.add(context, stats());
        }
    }
}
