package com.casa.panel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.CookieSyncManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

/** Muestra el panel de la casa a pantalla completa con el motor web de Android. Sirve como pantalla de inicio. */
public class MainActivity extends Activity {
    private static final String DIRECCION = "http://192.168.1.89:5050/app/casa";
    private static final String TITULO = "Casa"; // título de la página cuando cargó bien

    /** La pantalla se encendió con un golpecito y no con el botón. */
    static boolean porGolpe;
    private static final String FIREFOX = "org.mozilla.firefox", MUSICA = "https://m.youtube.com/";
    private static long musicaAbierta;

    private final Handler ui = new Handler();
    private Golpe golpe;
    private Actualizador actualizador;
    private long ultimoUso;
    private WebView web;
    private TextView aviso;
    private boolean fallo, enchufada, abierta, dormida;
    private int toques;
    private long primero;

    private final Runnable cargar = new Runnable() {
        @Override public void run() {
            fallo = false;
            web.loadUrl(direccion());
            // Si a los 30 segundos no terminó, se vuelve a intentar.
            ui.removeCallbacks(this);
            ui.postDelayed(this, 30000);
        }
    };

    /** La tablet se suspende sola, también enchufada. En el menú se puede elegir que enchufada quede prendida. */
    private final BroadcastReceiver avisos = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_BATTERY_CHANGED.equals(i.getAction())) {
                enchufada = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
                pantalla();
            } else if (!i.getBooleanExtra(ConnectivityManager.EXTRA_NO_CONNECTIVITY, false) && !isInitialStickyBroadcast()) {
                despertar(); // volvió el Wi-Fi: no se espera al próximo intento
            }
        }
    };

    /** Enchufar o desenchufar con la pantalla apagada cambia cuánto se puede escuchar. */
    private final BroadcastReceiver corriente = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            enchufada = Intent.ACTION_POWER_CONNECTED.equals(i.getAction());
            if (dormida) escuchar();
        }
    };

    private void escuchar() {
        long restan = enchufada ? -1 : Math.max(0, ultimoUso + Golpe.VENTANA - SystemClock.elapsedRealtime());
        golpe.escuchar(getPreferences(0).getInt("golpe", 2), restan);
    }

    private void pantalla() {
        boolean fija = enchufada && getPreferences(0).getBoolean("fija", false);
        if (fija) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void despertar() { web.loadUrl("javascript:void(window.despertar&&despertar())"); }

    private final Runnable revisar = new Runnable() {
        @Override public void run() {
            boolean bien = !fallo && TITULO.equals(web.getTitle());
            aviso.setVisibility(bien ? View.GONE : View.VISIBLE);
            aviso.setText("Sin conexión con el panel.\nReintentando...");
            if (!bien) ui.postDelayed(cargar, 5000);
        }
    };

    @Override protected void onCreate(Bundle estado) {
        super.onCreate(null);
        golpe = new Golpe(this);
        actualizador = new Actualizador(this);
        ultimoUso = SystemClock.elapsedRealtime();
        IntentFilter f = new IntentFilter(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        registerReceiver(corriente, f);
        // Al apretar el botón de encendido aparece el panel directo, sin pantalla de bloqueo.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        CookieSyncManager.createInstance(this);
        CookieManager.getInstance().setAcceptCookie(true);

        web = new WebView(this);
        web.setBackgroundColor(0xff1a1a1a);
        // Dibujo por software: sin placa de video no hay imágenes viejas que queden pegadas.
        web.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { return true; }
        });
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setSupportZoom(false);
        s.setSavePassword(false);
        s.setSaveFormData(false);
        s.setAllowFileAccess(false);
        s.setUserAgentString(s.getUserAgentString() + " CasaPanel/1.6"); // así la página sabe que puede pedir la música
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
                if (url.startsWith("casapanel:musica")) elegirMusica(url.substring(16));
                return !url.startsWith(direccion()); // no sale del panel
            }
            @Override public void onReceivedError(WebView v, int codigo, String texto, String url) {
                fallo = true;
            }
            @Override public void onPageFinished(WebView v, String url) {
                // Se espera un momento: en Android 4 el título puede llegar después.
                ui.removeCallbacks(cargar);
                ui.removeCallbacks(revisar);
                ui.postDelayed(revisar, 1000);
            }
        });

        aviso = new TextView(this);
        aviso.setBackgroundColor(0xff1a1a1a);
        aviso.setTextColor(Color.WHITE);
        aviso.setTextSize(26);
        aviso.setGravity(android.view.Gravity.CENTER);
        aviso.setText("Cargando...");

        FrameLayout todo = new FrameLayout(this);
        todo.addView(web, new FrameLayout.LayoutParams(-1, -1));
        todo.addView(aviso, new FrameLayout.LayoutParams(-1, -1));
        setContentView(todo);
        cargar.run();
        startService(new Intent(this, Musica.class));
    }

    private final Runnable actualizar = new Runnable() {
        @Override public void run() { actualizador.buscar(direccion(), false); }
    };

    private String direccion() { return getPreferences(0).getString("direccion", DIRECCION); }

    @Override protected void onResume() {
        super.onResume();
        golpe.detener();
        dormida = false;
        // Un golpe suelto no alarga los 10 minutos: solo el botón o tocar la pantalla.
        if (!porGolpe) ultimoUso = SystemClock.elapsedRealtime();
        porGolpe = false;
        web.onResume();
        web.resumeTimers();
        if (abierta) despertar();
        abierta = true;
        ui.removeCallbacks(actualizar);
        ui.postDelayed(actualizar, 8000);
        IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        f.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
        registerReceiver(avisos, f);
        CookieSyncManager.getInstance().startSync();
    }

    @Override protected void onPause() {
        unregisterReceiver(avisos);
        ui.removeCallbacks(actualizar);
        // Si se fue por otra aplicación, la pantalla sigue prendida y no hay nada que escuchar.
        dormida = !((PowerManager) getSystemService(POWER_SERVICE)).isScreenOn();
        if (dormida) escuchar();
        web.pauseTimers(); // suspendida no hace nada: ni red ni procesador
        CookieSyncManager.getInstance().stopSync();
        CookieSyncManager.getInstance().sync();
        web.onPause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        golpe.detener();
        unregisterReceiver(corriente);
        web.destroy();
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean si) {
        super.onWindowFocusChanged(si);
        // Android 4.0 no deja quitar la barra de abajo: solo atenuarla.
        if (si) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LOW_PROFILE);
    }

    /** Cinco toques seguidos en la esquina superior izquierda abren el menú. */
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            ultimoUso = SystemClock.elapsedRealtime();
            float zona = 90 * getResources().getDisplayMetrics().density;
            if (e.getX() > zona || e.getY() > zona) {
                toques = 0;
            } else {
                if (toques == 0 || e.getEventTime() - primero > 3000) { toques = 0; primero = e.getEventTime(); }
                if (++toques == 5) { toques = 0; menu(); return true; }
            }
        }
        return super.dispatchTouchEvent(e);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_MENU || k == KeyEvent.KEYCODE_SEARCH) return true;
        return super.dispatchKeyEvent(e);
    }

    /** Atrás no cierra el panel. */
    @Override public void onBackPressed() { }

    private void menu() {
        final SharedPreferences p = getPreferences(0);
        final boolean fija = p.getBoolean("fija", false);
        final int nivel = p.getInt("golpe", 2);
        new AlertDialog.Builder(this).setTitle("Casa Panel").setItems(new String[]{
                "Recargar",
                "Buscar actualización",
                golpe.hay() ? "Encender con un golpecito: " + Golpe.NIVELES[nivel] : "Sin sensor para el golpecito",
                fija ? "Enchufada: siempre prendida" : "Enchufada: también se apaga",
                "Cambiar la dirección",
                "Ajustes de Android",
                "Abrir otra aplicación"}, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int n) {
                        switch (n) {
                            case 0: cargar.run(); break;
                            case 1: actualizador.buscar(direccion(), true); break;
                            case 2: if (golpe.hay()) elegirGolpe(nivel); break;
                            case 3: p.edit().putBoolean("fija", !fija).commit(); pantalla(); break;
                            case 4: pedirDireccion(); break;
                            case 5: startActivity(new Intent(Settings.ACTION_SETTINGS)); break;
                            default: otraApp();
                        }
                    }
                }).show();
    }

    private void elegirGolpe(int nivel) {
        new AlertDialog.Builder(this).setTitle("¿Qué golpe la enciende?").setSingleChoiceItems(
                new String[]{"Ninguno", "Suave (más sensible)", "Medio", "Fuerte (menos sensible)"}, nivel,
                new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int n) {
                        getPreferences(0).edit().putInt("golpe", n).commit();
                        d.dismiss();
                    }
                }).show();
    }

    private void elegirMusica(final String pagina) {
        boolean suena = Musica.sonando;
        String tema = Musica.tema;
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Música").setMessage(
                suena ? "Está sonando desde el iPhone" + (tema.length() == 0 ? "." : ":\n" + tema)
                : Musica.visible ? "Desde el iPhone: poné un tema, tocá el icono de AirPlay y elegí \"" + Musica.NOMBRE + "\"."
                : "La tablet no está conectada al Wi-Fi.");
        b.setNegativeButton("Cerrar", null);
        if (suena) b.setPositiveButton("Cortar la música", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int n) { Musica.cortar(); }
        });
        else b.setNeutralButton("Abrir YouTube acá (lento)", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int n) { musica(pagina); }
        });
        b.show();
    }

    /** Abre YouTube en Firefox (YouTube Music no funciona en Android 4). Si ya se abrió hace poco, vuelve a esa pestaña sin cortar la música. */
    private void musica(String pedida) {
        // La página puede pedir otra dirección, pero solo de YouTube.
        String pagina = pedida.matches("\\?https://(m|www|music)\\.youtube\\.com/.*") ? pedida.substring(1) : MUSICA;
        long hora = SystemClock.elapsedRealtime();
        Intent volver = getPackageManager().getLaunchIntentForPackage(FIREFOX);
        if (volver == null) {
            Toast.makeText(this, "No encuentro Firefox en la tablet", Toast.LENGTH_LONG).show();
            return;
        }
        boolean sigue = musicaAbierta > 0 && hora - musicaAbierta < 6 * 3600000L;
        Intent i = sigue ? volver : new Intent(Intent.ACTION_VIEW, Uri.parse(pagina)).setPackage(FIREFOX);
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            if (!sigue) musicaAbierta = hora;
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No se pudo abrir Firefox", Toast.LENGTH_LONG).show();
        }
    }

    private void otraApp() {
        Intent apps = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        startActivityForResult(new Intent(Intent.ACTION_PICK_ACTIVITY).putExtra(Intent.EXTRA_INTENT, apps)
                .putExtra(Intent.EXTRA_TITLE, "Abrir"), 1);
    }

    @Override protected void onActivityResult(int pedido, int resultado, Intent elegida) {
        if (pedido == 1 && resultado == RESULT_OK && elegida != null) {
            startActivity(elegida.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    private void pedirDireccion() {
        final EditText campo = new EditText(this);
        campo.setSingleLine(true);
        campo.setText(direccion());
        new AlertDialog.Builder(this).setTitle("Dirección del panel").setView(campo)
                .setPositiveButton("Guardar", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int n) {
                        String nueva = campo.getText().toString().trim();
                        getPreferences(0).edit().putString("direccion", nueva.length() == 0 ? DIRECCION : nueva).commit();
                        cargar.run();
                    }
                }).setNegativeButton("Cancelar", null).show();
    }
}
