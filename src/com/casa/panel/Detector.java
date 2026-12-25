package com.casa.panel;

/** Reconoce un golpecito en las lecturas del acelerómetro. Java puro, para poder probarlo sin la tablet. */
final class Detector {
    private static final long ASENTAR = 1500; // al empezar se ignora: apretar el botón también sacude

    private final float umbral;
    private final float[] base = new float[3];
    private long inicio = -1;

    /** @param umbral cambio brusco, en m/s², que cuenta como golpe */
    Detector(float umbral) { this.umbral = umbral; }

    /** @return true si esta lectura es un golpe */
    boolean lectura(float x, float y, float z, long ms) {
        if (inicio < 0) {
            inicio = ms;
            base[0] = x; base[1] = y; base[2] = z;
            return false;
        }
        float dx = x - base[0], dy = y - base[1], dz = z - base[2];
        // La base sigue de a poco a la gravedad: inclinarla despacio no cuenta.
        base[0] += dx * 0.1f; base[1] += dy * 0.1f; base[2] += dz * 0.1f;
        return ms - inicio > ASENTAR && dx * dx + dy * dy + dz * dz > umbral * umbral;
    }
}
