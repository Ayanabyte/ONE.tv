package one.tv;

import android.content.Context;
import android.system.Os;
import android.system.OsConstants;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileReader;

/* JADX INFO: loaded from: classes.dex */
final class DeviceAccess {
    DeviceAccess() {
    }

    static void check(Context context) throws Throwable {
        Throwable th;
        FileDescriptor fileDescriptorOpen;
        Throwable th2;
        StringBuilder sb;
        Report.add(context, "=== Acceso a dispositivos desde la app ===");
        try {
            BufferedReader bufferedReader = new BufferedReader(new FileReader("/proc/self/attr/current"));
            try {
                Report.add(context, "Contexto SELinux del proceso: " + bufferedReader.readLine());
                bufferedReader.close();
                String[] strArr = {"/dev/sbinder", "/dev/tshmem"};
                for (int i = 0; i < 2; i++) {
                    String str = strArr[i];
                    try {
                        fileDescriptorOpen = Os.open(str, OsConstants.O_RDWR | OsConstants.O_CLOEXEC, 0);
                        try {
                            try {
                                Report.add(context, String.valueOf(str) + ": apertura O_RDWR permitida. No confirma acceso a servicios ni recepción de tablas.");
                                if (fileDescriptorOpen != null) {
                                    try {
                                        Os.close(fileDescriptorOpen);
                                    } catch (Exception e) {
                                        e = e;
                                        sb = new StringBuilder("Cerrar descriptor de comprobación: ");
                                        sb.append(Report.error(e));
                                        Report.add(context, sb.toString());
                                    }
                                }
                            } catch (Throwable th3) {
                                th2 = th3;
                                if (fileDescriptorOpen != null) {
                                    try {
                                        Os.close(fileDescriptorOpen);
                                    } catch (Exception e2) {
                                        Report.add(context, "Cerrar descriptor de comprobación: " + Report.error(e2));
                                    }
                                }
                                throw th2;
                            }
                        } catch (Exception e3) {
                            Exception e = e3;
                            Report.add(context, String.valueOf(str) + ": apertura O_RDWR falló · " + Report.error(e));
                            if (fileDescriptorOpen != null) {
                                try {
                                    Os.close(fileDescriptorOpen);
                                } catch (Exception e4) {
                                    e = e4;
                                    sb = new StringBuilder("Cerrar descriptor de comprobación: ");
                                    sb.append(Report.error(e));
                                    Report.add(context, sb.toString());
                                }
                            }
                        }
                    } catch (Exception e5) {
                        Exception e = e5;
                        fileDescriptorOpen = null;
                    } catch (Throwable th4) {
                        fileDescriptorOpen = null;
                        th2 = th4;
                    }
                }
                Report.add(context, "Comprobación terminada: solo abrir/cerrar; sin read, write, ioctl ni cambios de permisos.");
            } catch (Throwable th5) {
                th = th5;
                try {
                    bufferedReader.close();
                    throw th;
                } catch (Throwable th6) {
                    th = th6;
                    if (th == null) {
                        throw th;
                    }
                    if (th != th) {
                        try {
                            th.addSuppressed(th);
                        } catch (Exception e6) {
                            Report.add(context, "No se pudo leer el contexto propio: " + Report.error(e6));
                        }
                    }
                    throw th;
                }
            }
        } catch (Throwable th7) {
            th = th7;
            th = null;
        }
    }

    static void nativeDescriptors(Context context) {
        String[] list = new File("/proc/self/fd").list();
        if (list == null) {
            Report.add(context, "No se pueden consultar los descriptores propios.");
            return;
        }
        int i = 0;
        for (String str : list) {
            try {
                String str2 = Os.readlink("/proc/self/fd/" + str);
                if (str2.equals("/dev/sbinder") || str2.equals("/dev/tshmem")) {
                    i++;
                    Report.add(context, "Descriptor nativo propio: fd=" + str + " → " + str2);
                }
            } catch (Exception unused) {
            }
        }
        Report.add(context, "Descriptores propios hacia sbinder/tshmem: " + i + ". Solo se observa; no prueba que una transacción funcione.");
    }
}
