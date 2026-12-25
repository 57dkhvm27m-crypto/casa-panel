package com.casa.panel;

import java.math.BigInteger;
import java.security.MessageDigest;

/**
 * Las dos cuentas con la clave de AirPort Express que pide el iPhone. Es la clave pública y conocida que usan
 * todos los receptores AirPlay libres (shairport-sync entre otros); no es un secreto de esta casa.
 */
final class Clave {
    private static final String DER = ""
            + "MIIEpQIBAAKCAQEA59dE8qLieItsH1WgjrcFRKj6eUWqi+bGLOX1HL3U3GhC/j0Qg90u3sG/1CUtwC5vOYvfDmFI6oSFXi5ELabW"
            + "JmT2dKHzBJKa3k9ok+8t9ucRqMd6DZHJ2YCCLlDRKSKv6kDqnw4UwPdpOMXziC/AMj3Z/lUVX1G7WSHCAWKf1zNS1eLvqr+boEjX"
            + "uBOitnZ/bDzPHrTOZz0Dew0uowxf/+sG+NCK3eQJVxqcaJ/vEHKIVd2M+5qL71yJQ+87X6oV3eaYvt3zWZYD6z5vYTcrtij2VZ9Z"
            + "mni/UAaHqn9JdsBWLUEpVviYnhimNVvYFZeCXg/IdTQ+x4IRdiXNv5hEewIDAQABAoIBAQDl8Axy9XfWBLmkzkEiqoSwF0PsmVrP"
            + "zH9KsnwLGH+QZlvjWd8SWYGN7u1507HvhF5N3drJoVU3O14nDY4TFQAaLlJ9VM35AApXaLyY1ERrN7u9ALKd2LUwYhM7Km539O4y"
            + "UFYikE2nIPscEsA5ltpxOgUGCY7b7ez5NtD6nL1ZKauw7aNXmVAvmJTcuPxWmoktF3gDJKK2wxZuNGcJE0uFQEG4Z3BrWP7yoNuS"
            + "K3dii2jmlpPHr0O/KnPQtzI3eguhe0TwUem/eYSdyzMyVx/YpwkzwtYL3sR5k0o9rKQLtvLzfAqdBxBurcizaaA/L0HIgAmOit1G"
            + "JA2saMxTVPNhAoGBAPfgv1oeZxgxmotiCcMXFEQEWflzhWYTsXrhUIuz5jFua39GLS99ZEErhLdrwj8rDDViRVJ5skOp9zFvlYAH"
            + "s0xh92ji1E7V/ysnKBfsMrPkk5KSKPrnjndMoPdevWnVkgJ5jxFuNgxkOLMuG9i53B4yMvDTCRiIPMQ++N2iLDaRAoGBAO9v//mU"
            + "8eVkQaoANf0ZoMjW8CN4xwWA2cSEIHkd9AfFkftuv8oyLDCG3ZAf0vrhrrtkrfa7ef+AUb69DNggq4mHQAYBp7L+k5DKzJrKuO0r"
            + "+R0YbY9pZD1+/g9dVt91d6LQNepUE/yY2PP5CNoFmjedpLHMOPFdVgqDzDFxU8hLAoGBANDrr7xAJbqBjHVwIzQ4To9pb4BNeqDn"
            + "dk5Qe7fT3+/H1njGaC0/rXE0Qb7q5ySgnsCb3DvAcJyRM9SJ7OKlGt0FMSdJD5KG0XPIpAVNwgpXXH5MDJg09KHeh0kXo+QA6viF"
            + "Bi21y340NonnEfdf54PX4ZGS/Xac1UK+pLkBB+zRAoGAf0AY3H3qKS2lMEI4bzEFoHeK3G895pDaK3TFBVmD7fV0Zhov17fegFPM"
            + "wOII8MisYm9ZfT2Z0s5Ro3s5rkt+nvLAdfC/PYPKzTLalpGSwomSNYJcB9HNMlmhkGzc1JnLYT4iyUyx6pcZBmCd8bD0iwY/Fzcg"
            + "NDaUmbX9+XDvRA0CgYEAkE7pIPlE71qvfJQgoA9em0gILAuE4Pu13aKiJnfft7hIjbK+5kyb3TysZvoyDnb3HOKvInK7vXbKuU4I"
            + "SgxB2bB3HcYzQMGsz1qJ2gG0N5hvJpzwwhbhXqFKA4zaaSrw622wDniAK5MlIE0tIAKKP4yxNGjoD2QYjhBGuhvkWKY=";
    private static BigInteger p, q, dp, dq, qi, n;

    private Clave() { }

    private static synchronized void abrir() {
        if (n != null) return;
        byte[] d = Base64.leer(DER);
        BigInteger[] v = new BigInteger[9];
        int[] i = {0};
        largo(d, i); // la secuencia que envuelve todo
        for (int k = 0; k < 9; k++) {
            int l = largo(d, i);
            byte[] x = new byte[l];
            System.arraycopy(d, i[0], x, 0, l);
            v[k] = new BigInteger(x);
            i[0] += l;
        }
        p = v[4]; q = v[5]; dp = v[6]; dq = v[7]; qi = v[8]; n = v[1];
    }

    private static int largo(byte[] d, int[] i) {
        i[0]++;
        int l = d[i[0]++] & 255;
        if (l < 128) return l;
        int c = l & 127;
        l = 0;
        while (c-- > 0) l = l << 8 | d[i[0]++] & 255;
        return l;
    }

    private static byte[] cuenta(byte[] m) {
        abrir();
        BigInteger x = new BigInteger(1, m), a = x.modPow(dp, p), b = x.modPow(dq, q);
        byte[] r = b.add(q.multiply(qi.multiply(a.subtract(b)).mod(p))).toByteArray(), s = new byte[256];
        int l = Math.min(r.length, 256);
        System.arraycopy(r, r.length - l, s, 256 - l, l);
        return s;
    }

    /** Respuesta al desafío del iPhone. */
    static byte[] firmar(byte[] d) {
        byte[] m = new byte[256];
        java.util.Arrays.fill(m, (byte) 0xff);
        m[0] = 0; m[1] = 1;
        m[255 - d.length] = 0;
        System.arraycopy(d, 0, m, 256 - d.length, d.length);
        return cuenta(m);
    }

    /** Abre la clave con la que viene cifrada la música (RSA-OAEP con SHA-1). */
    static byte[] abrir(byte[] cifrado) throws Exception {
        byte[] m = cuenta(cifrado);
        mezclar(m, 21, 235, 1, 20);
        mezclar(m, 1, 20, 21, 235);
        int i = 41;
        while (i < 256 && m[i] == 0) i++;
        if (m[0] != 0 || i == 256 || m[i] != 1) throw new IllegalArgumentException("clave de sesión");
        byte[] r = new byte[255 - i];
        System.arraycopy(m, i + 1, r, 0, r.length);
        return r;
    }

    private static void mezclar(byte[] m, int semilla, int ls, int destino, int ld) throws Exception {
        MessageDigest h = MessageDigest.getInstance("SHA-1");
        for (int c = 0, k = 0; k < ld; c++) {
            h.update(m, semilla, ls);
            byte[] x = h.digest(new byte[]{0, 0, 0, (byte) c});
            for (int j = 0; j < 20 && k < ld; j++, k++) m[destino + k] ^= x[j];
        }
    }

    /** Base64 propio: el de Android no existe en las pruebas de escritorio. */
    static final class Base64 {
        private static final String L = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

        static byte[] leer(String s) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            int a = 0, b = 0;
            for (int i = 0; i < s.length(); i++) {
                int v = L.indexOf(s.charAt(i));
                if (v < 0) continue;
                a = a << 6 | v;
                b += 6;
                if (b >= 8) { b -= 8; o.write(a >> b); }
            }
            return o.toByteArray();
        }

        static String escribir(byte[] d) { // sin el relleno del final, como lo espera el iPhone
            StringBuilder s = new StringBuilder();
            int a = 0, b = 0;
            for (byte x : d) {
                a = a << 8 | x & 255;
                b += 8;
                while (b >= 6) { b -= 6; s.append(L.charAt(a >> b & 63)); }
            }
            if (b > 0) s.append(L.charAt(a << 6 - b & 63));
            return s.toString();
        }
    }
}
