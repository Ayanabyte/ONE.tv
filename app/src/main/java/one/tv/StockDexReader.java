package one.tv;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

/* JADX INFO: loaded from: classes.dex */
final class StockDexReader {
    StockDexReader() {
    }

    /* JADX WARN: Code duplicated, block: B:48:0x0096  */
    static String find(byte[] bArr, String str, int i) throws Exception {
        boolean z;
        if (bArr.length < 112 || bArr[0] != 100 || bArr[1] != 101 || bArr[2] != 120 || bArr[3] != 10 || bArr[7] != 0) {
            throw new IOException("Formato DEX no admitido");
        }
        if (number(bArr, 32) != bArr.length || number(bArr, 36) != 112 || number(bArr, 40) != 305419896) {
            throw new IOException("Cabecera DEX no válida");
        }
        int iNumber = number(bArr, 56);
        int iNumber2 = number(bArr, 60);
        if (iNumber2 < 0 || iNumber2 > bArr.length || iNumber > (bArr.length - iNumber2) / 4) {
            throw new IOException("Tabla DEX fuera de límites");
        }
        for (int i2 = 0; i2 < iNumber; i2++) {
            int iNumber3 = number(bArr, (i2 * 4) + iNumber2);
            int i3 = 0;
            int i4 = 0;
            int i5 = 0;
            while (true) {
                if (i3 >= 5) {
                    z = false;
                    break;
                }
                if (iNumber3 >= bArr.length) {
                    throw new IOException("Longitud DEX truncada");
                }
                int i6 = iNumber3 + 1;
                int i7 = bArr[iNumber3];
                if (i3 == 4 && (i7 & 240) != 0) {
                    throw new IOException("Longitud DEX desbordada");
                }
                i4 |= (i7 & 127) << i5;
                i5 += 7;
                if ((i7 & 128) == 0) {
                    z = true;
                    iNumber3 = i6;
                    break;
                }
                i3++;
                iNumber3 = i6;
            }
            if (!z) {
                throw new IOException("Longitud DEX no terminada");
            }
            if (i4 == i) {
                if (iNumber3 > (bArr.length - i) - 1) {
                    throw new IOException("Cadena DEX truncada");
                }
                int i8 = iNumber3 + i;
                if (bArr[i8] == 0) {
                    int i9 = 0;
                    while (true) {
                        if (i9 < i) {
                            byte b = bArr[iNumber3 + i9];
                            if (b < 32 || b > 126) {
                                break;
                            }
                            i9++;
                        } else {
                            byte[] bArrCopyOfRange = Arrays.copyOfRange(bArr, iNumber3, i8);
                            if (!str.equals(hex(MessageDigest.getInstance("SHA-256").digest(bArrCopyOfRange)))) {
                                break;
                            }
                            return new String(bArrCopyOfRange, StandardCharsets.US_ASCII);
                        }
                    }
                }
            }
        }
        return null;
    }

    private static int number(byte[] bArr, int i) throws IOException {
        if (i < 0 || i > bArr.length - 4) {
            throw new IOException("Lectura DEX fuera de límites");
        }
        long j = ((((long) bArr[i + 3]) & 255) << 24) | (((long) bArr[i]) & 255) | ((((long) bArr[i + 1]) & 255) << 8) | ((((long) bArr[i + 2]) & 255) << 16);
        if (j <= 2147483647L) {
            return (int) j;
        }
        throw new IOException("Valor DEX fuera de límites");
    }

    static String hex(byte[] bArr) {
        char[] charArray = "0123456789abcdef".toCharArray();
        StringBuilder sb = new StringBuilder(bArr.length * 2);
        for (byte b : bArr) {
            sb.append(charArray[(b & 255) >>> 4]);
            sb.append(charArray[b & 15]);
        }
        return sb.toString();
    }
}
