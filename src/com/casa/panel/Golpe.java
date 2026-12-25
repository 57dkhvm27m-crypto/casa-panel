package com.casa.panel;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;

/**
 * Enciende la pantalla con un golpecito. El acelerómetro no puede despertar a una tablet suspendida, así que mientras
 * escucha mantiene el procesador despierto: siempre si está enchufada, y hasta 10 minutos después del último uso si no.
 */
final class Golpe implements SensorEventListener {
    static final long VENTANA = 10 * 60 * 1000;
    static final String[] NIVELES = {"apagado", "suave", "medio", "fuerte"};
    private static final float[] UMBRALES = {0, 0.7f, 1.4f, 3f};

    private final SensorManager sensores;
    private final Sensor acelerometro;
    private final PowerManager energia;
    private final PowerManager.WakeLock despierto;
    private final Handler ui = new Handler();
    private Detector detector;
    private boolean escuchando;
    private final Runnable parar = new Runnable() {
        @Override public void run() { detener(); }
    };

    Golpe(Context c) {
        sensores = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        acelerometro = sensores.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        energia = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        despierto = energia.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "casa:golpe");
        despierto.setReferenceCounted(false);
    }

    boolean hay() { return acelerometro != null; }

    /** Con la pantalla apagada. @param restan milisegundos que puede escuchar; negativo: sin límite */
    void escuchar(int nivel, long restan) {
        detener();
        if (nivel <= 0 || acelerometro == null || restan == 0) return;
        if (restan < 0) {
            despierto.acquire();
        } else {
            despierto.acquire(restan + 1000);
            ui.postDelayed(parar, restan);
        }
        detector = new Detector(UMBRALES[nivel]);
        escuchando = sensores.registerListener(this, acelerometro, SensorManager.SENSOR_DELAY_FASTEST);
        if (!escuchando) detener();
    }

    void detener() {
        ui.removeCallbacks(parar);
        if (escuchando) sensores.unregisterListener(this);
        escuchando = false;
        if (despierto.isHeld()) despierto.release();
    }

    @SuppressWarnings("deprecation")
    @Override public void onSensorChanged(SensorEvent e) {
        if (!escuchando || !detector.lectura(e.values[0], e.values[1], e.values[2], SystemClock.elapsedRealtime())) return;
        // El tiempo de apagado normal de Android corre desde acá.
        energia.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP
                | PowerManager.ON_AFTER_RELEASE, "casa:prender").acquire(1000);
        MainActivity.porGolpe = true;
        detener();
    }

    @Override public void onAccuracyChanged(Sensor s, int a) { }
}
