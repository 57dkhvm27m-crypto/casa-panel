package com.casa.panel;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.net.ConnectivityManager;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManager;
import java.io.IOException;
import java.net.InetAddress;

/**
 * Hace que la tablet aparezca como parlante AirPlay en el iPhone. Se la puede encontrar con la pantalla prendida o
 * enchufada; con batería y la pantalla apagada no escucha nada, salvo que ya esté sonando.
 */
public class Musica extends Service implements Receptor.Salida {
    static final String NOMBRE = "Tablet";
    static volatile boolean visible, sonando;
    static volatile String tema = "";
    static volatile boolean pausada;
    /** Avisa a la pantalla que cambió algo. */
    static Runnable alCambiar;
    private String control;
    private static Musica viva;

    private final Handler ui = new Handler();
    private Receptor receptor;
    private Anuncio anuncio;
    private InetAddress ip;
    private String mac;
    private WifiManager wifi;
    private PowerManager energia;
    private PowerManager.WakeLock despierto;
    private WifiManager.WifiLock red;
    private WifiManager.MulticastLock grupo;
    private boolean enchufada;
    private AudioTrack parlante;
    private float volumen = 1;
    private volatile boolean esperando;

    /** Corta la música que llega del iPhone. */
    static void cortar() {
        final Musica m = viva;
        if (m != null && m.receptor != null) new Thread() { @Override public void run() { m.receptor.cortar(); } }.start();
    }

    private static void avisar() {
        Musica m = viva;
        if (m != null) m.ui.post(new Runnable() { @Override public void run() { if (alCambiar != null) alCambiar.run(); } });
    }

    /** Orden para el iPhone desde los botones del panel. @param no se ejecuta si el iPhone no la aceptó */
    static void orden(final String cual, final Runnable no) {
        final Musica m = viva;
        if (m == null || m.receptor == null) return;
        new Thread() {
            @Override public void run() {
                boolean bien = false;
                try {
                    Anuncio a = m.anuncio;
                    // Si recién se conectó, el control puede tardar un momento en aparecer.
                    for (int i = 0; i < 10 && a != null && a.control() == 0; i++) Thread.sleep(200);
                    bien = a != null && m.receptor.orden(cual, a.control());
                } catch (Exception e) { /* se avisa abajo */ }
                if (!bien) m.ui.post(no);
            }
        }.start();
    }

    private final Runnable callada = new Runnable() {
        @Override public void run() { pausada = true; avisar(); }
    };

    private final Runnable revisar = new Runnable() {
        @Override public void run() {
            // Una falla de la música nunca tiene que cerrar el panel, que es la pantalla de inicio.
            try { ordenar(); } catch (RuntimeException e) { e.printStackTrace(); }
        }

        private void ordenar() {
            ui.removeCallbacks(this);
            boolean prendida = energia.isScreenOn(), activa = prendida || enchufada || sonando;
            // Con la pantalla prendida no hace falta sostener nada.
            boolean sostener = sonando || enchufada && !prendida;
            if (sostener != despierto.isHeld()) { if (sostener) despierto.acquire(); else despierto.release(); }
            if (sostener != red.isHeld()) { if (sostener) red.acquire(); else red.release(); }
            if (activa != grupo.isHeld()) { if (activa) grupo.acquire(); else grupo.release(); }
            InetAddress nueva = activa ? direccion() : null;
            if (anuncio != null && (nueva == null || !nueva.equals(ip) || !anuncio.isAlive())) {
                anuncio.terminar();
                anuncio = null;
            }
            ip = nueva;
            if (ip != null && anuncio == null) {
                try {
                    if (receptor == null) receptor = new Receptor(mac, Musica.this);
                    anuncio = new Anuncio(ip, receptor.puerto(), mac, NOMBRE);
                    anuncio.buscar(control);
                    anuncio.start();
                } catch (IOException e) { anuncio = null; }
            }
            boolean antes = visible;
            visible = anuncio != null;
            if (antes != visible) avisar();
            if (activa) ui.postDelayed(this, 10000);
        }
    };

    private final BroadcastReceiver cambios = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_POWER_CONNECTED.equals(i.getAction())) enchufada = true;
            if (Intent.ACTION_POWER_DISCONNECTED.equals(i.getAction())) enchufada = false;
            revisar.run();
        }
    };

    private InetAddress direccion() {
        int d = wifi.getConnectionInfo() == null ? 0 : wifi.getConnectionInfo().getIpAddress();
        if (d == 0) return null;
        try {
            return InetAddress.getByAddress(new byte[]{(byte) d, (byte) (d >> 8), (byte) (d >> 16), (byte) (d >> 24)});
        } catch (IOException e) { return null; }
    }

    @Override public void onCreate() {
        super.onCreate();
        try { preparar(); } catch (RuntimeException e) { e.printStackTrace(); stopSelf(); }
    }

    private void preparar() {
        wifi = (WifiManager) getSystemService(WIFI_SERVICE);
        energia = (PowerManager) getSystemService(POWER_SERVICE);
        despierto = energia.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "casa:musica");
        despierto.setReferenceCounted(false);
        red = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "casa:musica");
        red.setReferenceCounted(false);
        grupo = wifi.createMulticastLock("casa:musica");
        grupo.setReferenceCounted(false);
        mac = getSharedPreferences("musica", 0).getString("mac", null);
        if (mac == null) {
            // Un número propio y fijo, para que el iPhone la reconozca siempre como la misma.
            mac = String.format(java.util.Locale.US, "0A%010X", new java.util.Random().nextLong() & 0xffffffffffL);
            getSharedPreferences("musica", 0).edit().putString("mac", mac).commit();
        }
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        enchufada = b != null && b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        f.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
        registerReceiver(cambios, f);
        viva = this;
        revisar.run();
    }

    @Override public int onStartCommand(Intent i, int banderas, int id) { return START_STICKY; }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onDestroy() {
        super.onDestroy();
        if (viva == null) return; // no llegó a arrancar
        viva = null;
        visible = sonando = false;
        ui.removeCallbacksAndMessages(null);
        unregisterReceiver(cambios);
        if (anuncio != null) anuncio.terminar();
        final Receptor r = receptor;
        if (r != null) new Thread() { @Override public void run() { r.terminar(); } }.start();
        if (despierto.isHeld()) despierto.release();
        if (red.isHeld()) red.release();
        if (grupo.isHeld()) grupo.release();
    }

    // ---- Sonido: lo llaman los hilos del receptor ----

    private synchronized AudioTrack parlante() {
        if (parlante == null) {
            int c = AudioFormat.CHANNEL_OUT_STEREO, f = AudioFormat.ENCODING_PCM_16BIT;
            int minimo = AudioTrack.getMinBufferSize(44100, c, f);
            parlante = new AudioTrack(AudioManager.STREAM_MUSIC, 44100, c, f, Math.max(minimo * 2, 44100), AudioTrack.MODE_STREAM);
            parlante.setStereoVolume(volumen, volumen);
        }
        if (parlante.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) parlante.play();
        return parlante;
    }

    @Override public void abrir(int muestras) { estado(true); }

    @Override public void control(String id) {
        control = id;
        Anuncio a = anuncio;
        if (a != null) a.buscar(id);
    }

    @Override public void sonar(short[] pcm, int n) {
        if (esperando) { esperando = false; ui.removeCallbacks(callada); if (pausada) { pausada = false; avisar(); } }
        int i = 0, vacias = 0;
        try {
            while (i < n && vacias < 3) {
                int l = parlante().write(pcm, i, n - i);
                if (l > 0) i += l; else { vacias++; Thread.sleep(4); }
            }
        } catch (IllegalStateException e) {
            // Se cerró justo en ese momento: el próximo pedazo lo abre de nuevo.
        } catch (InterruptedException e) { /* sigue */ }
    }

    @Override public synchronized void vaciar() {
        // Pasar de tema también vacía: solo es una pausa si no vuelve a sonar enseguida.
        esperando = true;
        ui.removeCallbacks(callada);
        ui.postDelayed(callada, 2500);
        if (parlante == null) return;
        try { parlante.pause(); parlante.flush(); } catch (IllegalStateException e) { /* ya estaba cerrado */ }
    }

    @Override public synchronized void volumen(float v) {
        volumen = v;
        if (parlante != null) parlante.setStereoVolume(v, v);
    }

    @Override public void tema(String titulo, String artista) {
        tema = artista.length() == 0 ? titulo : titulo + " - " + artista;
        avisar();
    }

    @Override public void cerrar() {
        synchronized (this) {
            if (parlante != null) parlante.release();
            parlante = null;
        }
        tema = "";
        ui.removeCallbacks(callada);
        estado(false);
    }

    @SuppressWarnings("deprecation")
    private void estado(final boolean si) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (viva == null) return;
                sonando = si;
                pausada = false;
                if (si) {
                    Notification n = new Notification.Builder(Musica.this).setSmallIcon(R.drawable.casa)
                            .setContentTitle("Música desde el iPhone").setContentText("Suena en la tablet").setOngoing(true)
                            .setContentIntent(PendingIntent.getActivity(Musica.this, 0, new Intent(Musica.this, MainActivity.class), 0))
                            .getNotification();
                    startForeground(1, n);
                } else stopForeground(true);
                revisar.run();
                if (alCambiar != null) alCambiar.run();
            }
        });
    }
}
