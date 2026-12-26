package com.casa.panel;

import com.beatofthedrum.alacdecoder.AlacDecodeUtils;
import com.beatofthedrum.alacdecoder.AlacFile;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Parlante AirPlay (solo sonido): recibe la música del iPhone y la entrega como sonido común. Java puro. */
final class Receptor {
    /** Lo que hace la tablet con el sonido. */
    interface Salida {
        void abrir(int muestras);                    // empieza una canción o lista
        void sonar(short[] pcm, int n);              // espera si todavía no hay lugar
        void vaciar();                               // pausa o salto: tirar lo que falta sonar
        void volumen(float v);                       // de 0 a 1
        void tema(String titulo, String artista);
        void control(String id);                     // hay un iPhone nuevo con control remoto (null: se fue)
        void cerrar();
    }

    private static final int LUGARES = 1024, ESPERA_MS = 1300;
    private static final long OLVIDO = 10 * 60 * 1000;

    private final Salida salida;
    private final byte[] mac;
    private final ServerSocket puerta;
    private volatile boolean fin;
    private Sesion actual;
    private volatile String remoto; // el permiso que da el iPhone para darle órdenes
    private volatile InetAddress quien;

    Receptor(String mac, Salida salida) throws IOException {
        this.salida = salida;
        this.mac = new byte[6];
        for (int i = 0; i < 6; i++) this.mac[i] = (byte) Integer.parseInt(mac.substring(i * 2, i * 2 + 2), 16);
        ServerSocket s;
        try { s = new ServerSocket(5100); } catch (IOException e) { s = new ServerSocket(0); }
        puerta = s;
        hilo("airplay", new Runnable() {
            @Override public void run() {
                while (!fin) {
                    try {
                        final Socket c = puerta.accept();
                        hilo("airplay-pedidos", new Runnable() { @Override public void run() { atender(c); } });
                    } catch (IOException e) { if (!fin) dormir(500); }
                }
            }
        });
    }

    int puerto() { return puerta.getLocalPort(); }

    void terminar() {
        fin = true;
        try { puerta.close(); } catch (IOException e) { /* ya estaba cerrada */ }
        cortar();
    }

    /** Suelta al iPhone que está conectado. */
    void cortar() { cambiar(null); }

    private void cambiar(Sesion nueva) {
        Sesion vieja;
        synchronized (this) { vieja = actual; actual = nueva; }
        if (vieja != null && vieja != nueva) {
            vieja.cerrar();
            try { vieja.iphone.close(); } catch (IOException e) { /* ya estaba cerrada */ }
        }
    }

    private void soltar(Sesion s) {
        synchronized (this) { if (actual == s) actual = null; }
        s.cerrar();
    }

    private static Thread hilo(String n, final Runnable r) {
        Thread t = new Thread(new Runnable() {
            // Una falla de la música nunca tiene que cerrar el panel.
            @Override public void run() { try { r.run(); } catch (Throwable e) { e.printStackTrace(); } }
        }, n);
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static void dormir(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { /* sigue */ } }

    private static long ahora() { return System.nanoTime() / 1000000; }

    /** Le da una orden al iPhone: playpause, nextitem o previtem. @return si la aceptó */
    boolean orden(String cual, int puertoControl) {
        String r = remoto;
        InetAddress q = quien;
        if (r == null || q == null || puertoControl == 0) return false;
        Socket c = new Socket();
        try {
            c.connect(new java.net.InetSocketAddress(q, puertoControl), 3000);
            c.setSoTimeout(3000);
            c.getOutputStream().write(("GET /ctrl-int/1/" + cual + " HTTP/1.1\r\nHost: " + q.getHostAddress() + ":" + puertoControl
                    + "\r\nActive-Remote: " + r + "\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
            String l = renglon(new BufferedInputStream(c.getInputStream()));
            return l != null && l.matches("HTTP/1\\.[01] 2.*");
        } catch (IOException e) {
            return false;
        } finally {
            try { c.close(); } catch (IOException e) { /* ya estaba cerrada */ }
        }
    }

    // ---- Pedidos del iPhone ----

    private void atender(Socket c) {
        Sesion s = null;
        try {
            c.setTcpNoDelay(true);
            c.setKeepAlive(true);
            InputStream in = new BufferedInputStream(c.getInputStream());
            String linea;
            while ((linea = renglon(in)) != null) {
                if (linea.length() == 0) continue;
                String metodo = linea.split(" ")[0];
                Map<String, String> h = new HashMap<String, String>();
                String x;
                while ((x = renglon(in)) != null && x.length() > 0) {
                    int k = x.indexOf(':');
                    if (k > 0) h.put(x.substring(0, k).trim().toLowerCase(Locale.US), x.substring(k + 1).trim());
                }
                int largo = h.containsKey("content-length") ? Integer.parseInt(h.get("content-length")) : 0;
                if (largo < 0 || largo > 8 << 20) return;
                byte[] cuerpo = new byte[largo];
                for (int i = 0; i < largo; ) {
                    int l = in.read(cuerpo, i, largo - i);
                    if (l < 0) return;
                    i += l;
                }
                StringBuilder r = new StringBuilder();
                String estado = "200 OK", texto = null;
                if (h.containsKey("apple-challenge")) r.append("Apple-Response: ").append(desafio(h.get("apple-challenge"), c.getLocalAddress())).append("\r\n");
                if (metodo.equals("OPTIONS")) {
                    r.append("Public: ANNOUNCE, SETUP, RECORD, PAUSE, FLUSH, TEARDOWN, OPTIONS, GET_PARAMETER, SET_PARAMETER\r\n");
                } else if (metodo.equals("ANNOUNCE")) {
                    if (s != null) soltar(s);
                    s = null;
                    try {
                        s = new Sesion(new String(cuerpo, "UTF-8"), c);
                        cambiar(s);
                        remoto = h.get("active-remote");
                        quien = c.getInetAddress();
                        salida.control(remoto == null ? null : h.get("dacp-id"));
                    } catch (Exception e) { estado = "415 Unsupported Media Type"; }
                } else if (metodo.equals("SETUP") && s != null) {
                    r.append("Transport: ").append(s.preparar(h.get("transport"))).append("\r\nSession: 1\r\n");
                } else if (metodo.equals("RECORD") && s != null) {
                    s.desde(h.get("rtp-info"));
                    r.append("Audio-Latency: 11025\r\n");
                } else if ((metodo.equals("FLUSH") || metodo.equals("PAUSE")) && s != null) {
                    s.desde(h.get("rtp-info"));
                } else if (metodo.equals("SET_PARAMETER")) {
                    String tipo = String.valueOf(h.get("content-type"));
                    if (tipo.startsWith("text/parameters")) volumen(new String(cuerpo, "UTF-8"));
                    else if (tipo.startsWith("application/x-dmap-tagged")) tema(cuerpo);
                } else if (metodo.equals("GET_PARAMETER")) {
                    if (new String(cuerpo, "UTF-8").startsWith("volume")) texto = "volume: " + volumen + "\r\n";
                } else if (metodo.equals("TEARDOWN")) {
                    if (s != null) soltar(s);
                    s = null;
                    r.append("Connection: close\r\n");
                } else {
                    estado = "501 Not Implemented";
                }
                if (texto != null) r.append("Content-Type: text/parameters\r\nContent-Length: ").append(texto.length()).append("\r\n");
                String todo = "RTSP/1.0 " + estado + "\r\nCSeq: " + h.get("cseq") + "\r\nServer: AirTunes/105.1\r\nAudio-Jack-Status: connected; type=analog\r\n"
                        + r + "\r\n" + (texto == null ? "" : texto);
                c.getOutputStream().write(todo.getBytes("UTF-8"));
                c.getOutputStream().flush();
            }
        } catch (IOException e) {
            // Se fue el iPhone.
        } catch (RuntimeException e) {
            // Pedido roto: se corta esa conexión y nada más.
        } finally {
            if (s != null) soltar(s);
            try { c.close(); } catch (IOException e) { /* ya estaba cerrada */ }
        }
    }

    private static String renglon(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) >= 0 && b != '\n') {
            if (b != '\r') o.write(b);
            if (o.size() > 16384) throw new IOException("renglón largo");
        }
        return b < 0 && o.size() == 0 ? null : o.toString("UTF-8");
    }

    private String desafio(String d, InetAddress ip) {
        byte[] a = Clave.Base64.leer(d), i = ip.getAddress(), t = new byte[Math.max(32, a.length + i.length + 6)];
        System.arraycopy(a, 0, t, 0, a.length);
        System.arraycopy(i, 0, t, a.length, i.length);
        System.arraycopy(mac, 0, t, a.length + i.length, 6);
        return Clave.Base64.escribir(Clave.firmar(t));
    }

    private volatile float volumen;

    private void volumen(String t) {
        for (String l : t.split("\r?\n")) {
            if (!l.startsWith("volume:")) continue;
            try { volumen = Float.parseFloat(l.substring(7).trim()); } catch (NumberFormatException e) { continue; }
            salida.volumen(volumen <= -100 ? 0 : (float) Math.pow(10, Math.max(-30, Math.min(0, volumen)) / 20));
        }
    }

    private void tema(byte[] b) throws IOException {
        String titulo = "", artista = "";
        int i = 0;
        while (i + 8 <= b.length) {
            String k = new String(b, i, 4, "ISO-8859-1");
            int l = (b[i + 4] & 255) << 24 | (b[i + 5] & 255) << 16 | (b[i + 6] & 255) << 8 | b[i + 7] & 255;
            i += 8;
            if (k.equals("mlit")) continue; // lo de adentro va seguido
            if (l < 0 || l > b.length - i) break;
            if (k.equals("minm")) titulo = new String(b, i, l, "UTF-8");
            if (k.equals("asar")) artista = new String(b, i, l, "UTF-8");
            i += l;
        }
        salida.tema(titulo, artista);
    }

    // ---- Sonido ----

    private final class Sesion {
        final Socket iphone;
        final byte[][] lugar = new byte[LUGARES][];
        final int[] numero = new int[LUGARES];
        final int cuadro, ritmo, canales, colchon;
        final boolean crudo;
        final AlacFile alac;
        final SecretKeySpec clave;
        final IvParameterSpec iv;
        DatagramSocket sonido, control, hora;
        int suControl, suHora;
        // Todo lo que sigue se toca con el candado de la sesión.
        int lee, escribe, minimo;
        boolean empezo, hayMinimo, sonando, abierta, cerrada;
        long ultimo = ahora();

        Sesion(String sdp, Socket iphone) throws Exception {
            this.iphone = iphone;
            String fmtp = null, k = null, v = null;
            boolean l16 = false;
            for (String l : sdp.split("\r?\n")) {
                if (l.startsWith("a=fmtp:")) fmtp = l.substring(7).trim();
                if (l.startsWith("a=rsaaeskey:")) k = l.substring(12);
                if (l.startsWith("a=aesiv:")) v = l.substring(8);
                if (l.startsWith("a=rtpmap:") && l.contains("L16")) l16 = true;
                if (l.startsWith("a=rtpmap:") && l.contains("mpeg4")) throw new IOException("AAC");
            }
            crudo = l16;
            clave = k == null ? null : new SecretKeySpec(Clave.abrir(Clave.Base64.leer(k)), "AES");
            iv = k == null ? null : new IvParameterSpec(Clave.Base64.leer(v));
            if (l16) {
                cuadro = 352; ritmo = 44100; canales = 2; alac = null;
            } else {
                String[] f = fmtp.split(" +");
                cuadro = Integer.parseInt(f[1]);
                canales = Integer.parseInt(f[7]);
                ritmo = Integer.parseInt(f[11]);
                if (!f[3].equals("16") || canales != 2 || cuadro < 1 || cuadro > 8192) throw new IOException("formato");
                alac = AlacDecodeUtils.create_alac(16, canales);
                alac.setinfo_max_samples_per_frame = cuadro;
                alac.setinfo_7a = Integer.parseInt(f[2]);
                alac.setinfo_sample_size = 16;
                alac.setinfo_rice_historymult = Integer.parseInt(f[4]);
                alac.setinfo_rice_initialhistory = Integer.parseInt(f[5]);
                alac.setinfo_rice_kmodifier = Integer.parseInt(f[6]);
                alac.setinfo_7f = canales;
                alac.setinfo_80 = Integer.parseInt(f[8]);
                alac.setinfo_8a_rate = ritmo;
            }
            colchon = Math.max(3, ESPERA_MS * ritmo / 1000 / cuadro);
        }

        String preparar(String t) throws IOException {
            suControl = dato(t, "control_port=");
            suHora = dato(t, "timing_port=");
            sonido = new DatagramSocket();
            control = new DatagramSocket();
            hora = new DatagramSocket();
            sonido.setReceiveBufferSize(512 * 1024);
            hilo("airplay-sonido", new Runnable() { @Override public void run() { escuchar(sonido); } });
            hilo("airplay-control", new Runnable() { @Override public void run() { escuchar(control); } });
            hilo("airplay-hora", new Runnable() { @Override public void run() { preguntarHora(); } });
            Thread p = hilo("airplay-parlante", new Runnable() { @Override public void run() { reproducir(); } });
            p.setPriority(Thread.MAX_PRIORITY);
            return "RTP/AVP/UDP;unicast;interleaved=0-1;mode=record;control_port=" + control.getLocalPort()
                    + ";timing_port=" + hora.getLocalPort() + ";server_port=" + sonido.getLocalPort();
        }

        private int dato(String t, String n) {
            int i = t == null ? -1 : t.indexOf(n);
            if (i < 0) return 0;
            String x = t.substring(i + n.length()).split("[^0-9]")[0];
            return x.length() == 0 ? 0 : Integer.parseInt(x);
        }

        /** Inicio, pausa o salto: lo guardado ya no sirve. */
        void desde(String info) {
            synchronized (this) {
                int s = info == null || !info.contains("seq=") ? -1 : dato(info, "seq=");
                hayMinimo = s >= 0;
                minimo = s & 0xffff;
                borrar();
            }
            salida.vaciar();
        }

        private void borrar() {
            Arrays.fill(lugar, null);
            empezo = false;
            sonando = false;
            ultimo = ahora();
            notifyAll();
        }

        void cerrar() {
            synchronized (this) {
                if (cerrada) return;
                cerrada = true;
                notifyAll();
            }
            for (DatagramSocket d : new DatagramSocket[]{sonido, control, hora}) if (d != null) d.close();
            salida.vaciar(); // destraba al que está sonando
        }

        private void escuchar(DatagramSocket d) {
            byte[] b = new byte[65536];
            while (!d.isClosed()) {
                DatagramPacket p = new DatagramPacket(b, b.length);
                try { d.receive(p); } catch (IOException e) { if (d.isClosed()) return; dormir(20); continue; }
                if (!p.getAddress().equals(iphone.getInetAddress())) continue;
                int n = p.getLength(), i = 0, tipo = n < 4 ? 0 : b[1] & 0x7f;
                if (tipo == 0x56) i = 4; // un paquete repetido viene envuelto
                else if (tipo != 0x60) continue;
                if (n - i < 28) continue;
                llego((b[i + 2] & 255) << 8 | b[i + 3] & 255, Arrays.copyOfRange(b, i + 12, n));
            }
        }

        private void llego(int s, byte[] datos) {
            int pedir = -1, cuantos = 0;
            synchronized (this) {
                if (hayMinimo && dif(s, minimo) < 0) return;
                hayMinimo = false;
                if (empezo && Math.abs(dif(s, escribe)) > LUGARES / 2) borrar();
                if (!empezo) { empezo = true; lee = s; escribe = s; }
                int d = dif(s, escribe);
                if (d >= 0) {
                    if (d > 0) { pedir = escribe; cuantos = d; }
                    escribe = s + 1 & 0xffff;
                } else if (dif(s, lee) < 0) {
                    if (sonando || dif(escribe, s) >= LUGARES) return; // tarde
                    lee = s; // llegaron cruzados al empezar
                }
                lugar[s % LUGARES] = datos;
                numero[s % LUGARES] = s;
                ultimo = ahora();
                notifyAll();
            }
            if (cuantos > 0) repetir(pedir, cuantos);
        }

        private int dif(int a, int b) { return (short) (a - b); }

        private void repetir(int s, int n) {
            if (suControl == 0) return;
            byte[] m = {(byte) 0x80, (byte) 0xd5, 0, 1, (byte) (s >> 8), (byte) s, (byte) (n >> 8), (byte) n};
            try { control.send(new DatagramPacket(m, 8, iphone.getInetAddress(), suControl)); } catch (IOException e) { /* se verá como un hueco */ }
        }

        private void preguntarHora() {
            byte[] b = new byte[128];
            try { hora.setSoTimeout(3000); } catch (IOException e) { return; }
            while (!hora.isClosed()) {
                byte[] m = new byte[32];
                m[0] = (byte) 0x80; m[1] = (byte) 0xd2; m[3] = 7;
                long t = System.currentTimeMillis(), seg = t / 1000 + 2208988800L, f = (t % 1000 << 32) / 1000;
                for (int i = 0; i < 4; i++) { m[24 + i] = (byte) (seg >> 24 - 8 * i); m[28 + i] = (byte) (f >> 24 - 8 * i); }
                try {
                    if (suHora != 0) hora.send(new DatagramPacket(m, 32, iphone.getInetAddress(), suHora));
                    hora.receive(new DatagramPacket(b, b.length)); // la respuesta no hace falta: no se sincroniza con video
                } catch (IOException e) { /* sin respuesta */ }
                if (!hora.isClosed()) dormir(3000);
            }
        }

        private void reproducir() {
            short[] pcm = new short[(cuadro + 1) * 2];
            int[] suelto = new int[cuadro * 2 + 16];
            Cipher aes = null;
            float nivel = colchon, normal = colchon; // cuánto hay guardado, y cuánto es lo habitual con este iPhone
            int insistio = -1, cuadros = 0, medir = 8 * ritmo / cuadro;
            try {
                if (clave != null) aes = Cipher.getInstance("AES/CBC/NoPadding");
                while (true) {
                    byte[] d;
                    int falta = -1, ajuste = 0;
                    boolean abrir = false;
                    synchronized (this) {
                        while (!cerrada && !(empezo && dif(escribe, lee) >= (sonando ? 1 : colchon))) {
                            if (sonando) { sonando = false; } // se vació: juntar de nuevo
                            if (ahora() - ultimo > OLVIDO) break;
                            wait(5000);
                        }
                        if (cerrada) break;
                        if (!sonando && !(empezo && dif(escribe, lee) >= colchon)) { d = null; falta = -2; }
                        else {
                            if (!sonando) { sonando = true; nivel = dif(escribe, lee); cuadros = 0; }
                            if (!abierta) { abierta = true; abrir = true; }
                            int l = lee % LUGARES;
                            d = lugar[l] != null && numero[l] == lee ? lugar[l] : null;
                            lugar[l] = null;
                            lee = lee + 1 & 0xffff;
                            int queda = dif(escribe, lee);
                            // Los relojes del iPhone y de la tablet no son iguales: se corrige de a una muestra, que no se oye.
                            nivel += (queda - nivel) * Math.min(0.2f, cuadro / 100000f);
                            if (++cuadros < medir) normal = nivel;
                            else ajuste = nivel > normal * 1.12f ? -1 : nivel < normal * 0.88f ? 1 : 0;
                            // Segundo pedido para lo que sigue faltando cerca de su turno.
                            int cerca = lee + Math.max(1, colchon / 4) & 0xffff;
                            if (dif(escribe, cerca) > 0 && (lugar[cerca % LUGARES] == null || numero[cerca % LUGARES] != cerca) && insistio != cerca) falta = insistio = cerca;
                        }
                    }
                    if (falta == -2) { soltar(this); try { iphone.close(); } catch (IOException e) { /* ya estaba cerrada */ } break; }
                    if (abrir) salida.abrir(ritmo);
                    if (falta >= 0) repetir(falta, 1);
                    int n = cuadro;
                    if (d == null || (n = decodificar(d, aes, suelto, pcm)) <= 0) { n = cuadro; Arrays.fill(pcm, 0, n * 2, (short) 0); }
                    if (ajuste < 0 && n > 2) n--;
                    else if (ajuste > 0) { pcm[n * 2] = pcm[n * 2 - 2]; pcm[n * 2 + 1] = pcm[n * 2 - 1]; n++; }
                    salida.sonar(pcm, n * 2);
                }
            } catch (Exception e) {
                soltar(this);
            } finally {
                boolean estaba;
                synchronized (Receptor.this) { estaba = actual == null; }
                if (estaba) salida.cerrar();
            }
        }

        private int decodificar(byte[] d, Cipher aes, int[] suelto, short[] pcm) {
            try {
                byte[] c = new byte[d.length + 8]; // el decodificador mira unos bytes más allá del final
                int e = 0;
                if (aes != null) {
                    e = d.length & ~15;
                    aes.init(Cipher.DECRYPT_MODE, clave, iv);
                    aes.doFinal(d, 0, e, c, 0);
                }
                System.arraycopy(d, e, c, e, d.length - e);
                int n;
                if (crudo) {
                    n = Math.min(cuadro, d.length / 4);
                    for (int i = 0; i < n * 2; i++) pcm[i] = (short) (c[i * 2] << 8 | c[i * 2 + 1] & 255);
                } else {
                    n = Math.min(cuadro, AlacDecodeUtils.decode_frame(alac, c, suelto, 0) / 4);
                    for (int i = 0; i < n * 2; i++) pcm[i] = (short) suelto[i];
                }
                return n;
            } catch (Exception malo) { return 0; } // paquete dañado: un instante de silencio
        }
    }
}
