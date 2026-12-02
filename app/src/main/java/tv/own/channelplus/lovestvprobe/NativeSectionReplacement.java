package tv.own.channelplus.lovestvprobe;

import one.tv.Report;

import android.content.Context;
import android.os.Process;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.Reader;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/* JADX INFO: loaded from: classes.dex */
public final class NativeSectionReplacement {
    private static final String HBB = "d33e4441a269f26abaae2229119506ff1f0d24972191f256e22a83c0e4758c75";
    private static final String SITA = "8abcdd1923118e2e97533cc071bafaa22f7c0198ea8768d3f3ea0331cabd9541";

    NativeSectionReplacement() {
    }

    static Map<Long, String> readMaps(Reader reader) throws IOException {
        LinkedHashMap linkedHashMap = new LinkedHashMap();
        BufferedReader bufferedReader = new BufferedReader(reader);
        while (true) {
            String line = bufferedReader.readLine();
            if (line == null) {
                return linkedHashMap;
            }
            String[] strArrSplit = line.trim().split("\\s+", 6);
            if (strArrSplit.length == 6) {
                String name = new File(strArrSplit[5]).getName();
                if (name.equals("libsitatv.so") || name.equals("libhbbtv-server.so")) {
                    try {
                        long j = Long.parseLong(strArrSplit[2], 16);
                        long j2 = Long.parseLong(strArrSplit[0].split("-")[0], 16);
                        if (j != 0) {
                            continue;
                        } else {
                            if (linkedHashMap.containsKey(Long.valueOf(j2)) && !((String) linkedHashMap.get(Long.valueOf(j2))).equals(strArrSplit[5])) {
                                throw new IOException("Base de módulo ambigua");
                            }
                            linkedHashMap.put(Long.valueOf(j2), strArrSplit[5]);
                        }
                    } catch (NumberFormatException unused) {
                        throw new IOException("Mapa de módulo mal formado");
                    }
                }
            }
        }
    }

    /* JADX INFO: Access modifiers changed from: package-private */
    public static void measure(Context context) {
        try {
            if (Process.is64Bit()) {
                throw new IOException("El adaptador requiere ARM32");
            }
            Throwable th = null;
            try {
                FileReader fileReader = new FileReader("/proc/self/maps");
                try {
                    Map<Long, String> maps = readMaps(fileReader);
                    fileReader.close();
                    ArrayList arrayList = new ArrayList();
                    for (Map.Entry<Long, String> entry : maps.entrySet()) {
                        Report.add(context, "Módulo: " + Long.toHexString(entry.getKey().longValue()) + " · " + entry.getValue());
                        if (new File(entry.getValue()).getName().equals("libhbbtv-server.so")) {
                            arrayList.add(entry.getKey());
                        }
                    }
                    if (arrayList.size() != 1) {
                        throw new IOException("Número de motores HbbTV inesperado: " + arrayList.size());
                    }
                    Long l = (Long) arrayList.get(0);
                    long jLongValue = l.longValue();
                    verify(context, maps.get(l), HBB);
                    System.loadLibrary("sectionprobe");
                    long jProviderBase = NativeSection.providerBase(jLongValue);
                    String str = maps.get(Long.valueOf(jProviderBase));
                    if (str == null || !new File(str).getName().equals("libsitatv.so")) {
                        throw new IOException("Proveedor efectivo no corresponde a un módulo mapeado");
                    }
                    verify(context, str, SITA);
                    Report.add(context, "Enlace efectivo verificado: motor=" + Long.toHexString(jLongValue) + " → proveedor=" + Long.toHexString(jProviderBase) + " · " + str);
                    Report.add(context, "Solo se comprueba reservar/liberar un identificador. No se activan filtros ni se modifica el canal.");
                    Report.add(context, NativeSection.measure(jProviderBase));
                } catch (Throwable th2) {
                    fileReader.close();
                    throw th2;
                }
            } catch (Throwable th3) {
                if (0 == 0) {
                    throw th3;
                }
                if (null == th3) {
                    throw null;
                }
                th.addSuppressed(th3);
                throw null;
            }
        } catch (Throwable th4) {
            Report.add(context, "Diagnóstico directo detenido: " + Report.error(th4));
        }
        Report.add(context, "=== Fin diagnóstico directo 1.12 ===");
    }

    private static void verify(Context context, String str, String str2) throws Exception {
        int i;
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
                Report.add(context, "Huella del módulo seleccionado: " + ((Object) sb));
                if (!str2.contentEquals(sb)) {
                    throw new IOException("Módulo seleccionado distinto al analizado; sin transacciones");
                }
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
