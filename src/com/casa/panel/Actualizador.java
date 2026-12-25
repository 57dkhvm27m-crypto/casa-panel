package com.casa.panel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Handler;
import android.webkit.CookieManager;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONObject;

/**
 * Busca versiones nuevas. Android 4 ya no puede hablar con GitHub (exige TLS 1.2), así que pregunta al servidor de la
 * casa, que es el que mira el repositorio. Android solo acepta la actualización si tiene la misma firma.
 */
final class Actualizador {
    private static final long CADA = 30 * 60 * 1000, PREGUNTAR = 24 * 60 * 60 * 1000;
    private static final int MAXIMO = 5 * 1024 * 1024;

    private final Activity a;
    private final Handler ui = new Handler();
    private long ultima;
    private boolean buscando;

    Actualizador(Activity a) { this.a = a; }

    void buscar(final String direccion, final boolean pedido) {
        long ahora = System.currentTimeMillis();
        if (buscando || (!pedido && Math.abs(ahora - ultima) < CADA)) return;
        final String cookie = CookieManager.getInstance().getCookie(direccion);
        if (cookie == null) { if (pedido) decir("Primero entrá al panel con tu clave"); return; }
        ultima = ahora;
        buscando = true;
        new Thread(new Runnable() {
            @Override public void run() {
                String error = null;
                File apk = null;
                PackageInfo nueva = null;
                try {
                    int mia = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionCode;
                    JSONObject v = new JSONObject(new String(bajar(direccion + "?accion=version", cookie), "UTF-8"));
                    if (v.optInt("codigo") > mia) {
                        byte[] datos = bajar(direccion + "?accion=apk", cookie);
                        // El instalador de Android 4 corre como otro usuario y tiene que poder leerlo.
                        FileOutputStream s = a.openFileOutput("nueva.apk", Context.MODE_WORLD_READABLE);
                        try { s.write(datos); } finally { s.close(); }
                        apk = a.getFileStreamPath("nueva.apk");
                        nueva = a.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
                        if (nueva == null || !a.getPackageName().equals(nueva.packageName) || nueva.versionCode <= mia) {
                            throw new IOException("archivo no válido");
                        }
                    }
                } catch (Exception e) {
                    nueva = null;
                    error = "No se pudo buscar la actualización";
                }
                final String fallo = error;
                final File archivo = apk;
                final PackageInfo lista = nueva;
                ui.post(new Runnable() {
                    @Override public void run() {
                        buscando = false;
                        if (a.isFinishing()) return;
                        if (lista != null) ofrecer(archivo, lista, pedido);
                        else if (pedido) decir(fallo != null ? fallo : "Ya tenés la última versión");
                    }
                });
            }
        }).start();
    }

    private void ofrecer(final File apk, final PackageInfo nueva, boolean pedido) {
        final SharedPreferences p = a.getSharedPreferences("actualizar", 0);
        final long ahora = System.currentTimeMillis();
        if (!pedido && p.getInt("version", 0) == nueva.versionCode && ahora - p.getLong("cuando", 0) < PREGUNTAR) return;
        new AlertDialog.Builder(a).setTitle("Hay una versión nueva")
                .setMessage("Casa Panel " + nueva.versionName + " está lista. Android te va a pedir que confirmes.")
                .setPositiveButton("Instalar", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int n) {
                        a.startActivity(new Intent(Intent.ACTION_VIEW)
                                .setDataAndType(Uri.fromFile(apk), "application/vnd.android.package-archive"));
                    }
                }).setNegativeButton("Más tarde", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int n) {
                        p.edit().putInt("version", nueva.versionCode).putLong("cuando", ahora).commit();
                    }
                }).show();
    }

    private void decir(String texto) { Toast.makeText(a, texto, Toast.LENGTH_LONG).show(); }

    private static byte[] bajar(String url, String cookie) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(40000);
            c.setRequestProperty("X-Panel", "1");
            c.setRequestProperty("Cookie", cookie);
            if (c.getResponseCode() != 200) throw new IOException("respuesta " + c.getResponseCode());
            InputStream e = c.getInputStream();
            ByteArrayOutputStream s = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = e.read(b)) > 0) {
                s.write(b, 0, n);
                if (s.size() > MAXIMO) throw new IOException("demasiado grande");
            }
            return s.toByteArray();
        } finally {
            c.disconnect();
        }
    }
}
