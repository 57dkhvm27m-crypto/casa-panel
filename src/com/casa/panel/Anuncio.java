package com.casa.panel;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;

/** Avisa en la red que la tablet es un parlante AirPlay (mDNS/Bonjour). Android 4.0 no trae nada para esto. Java puro. */
final class Anuncio extends Thread {
    private static final String[] TXT = {"txtvers=1", "ch=2", "cn=0,1", "ek=1", "et=0,1", "sv=false", "da=true", "sr=44100",
            "ss=16", "pw=false", "vn=65537", "tp=UDP", "vs=105.1", "am=CasaPanel", "fv=76400.10", "md=0", "sf=0x4"};
    private static final String[] TIPO = {"_raop", "_tcp", "local"}, TODOS = {"_services", "_dns-sd", "_udp", "local"};
    private static final int PTR = 12, TXTR = 16, SRV = 33, A = 1, CUALQUIERA = 255;

    private final InetAddress ip, grupo;
    private final int puerto;
    private final String[] servicio, equipo;
    private volatile boolean fin;
    // El control remoto del iPhone: se anuncia con un nombre propio y hay que averiguar en qué puerto atiende.
    private volatile String control;
    private volatile int puertoControl;
    private MulticastSocket red;

    Anuncio(InetAddress ip, int puerto, String mac, String nombre) throws IOException {
        super("anuncio");
        this.ip = ip;
        this.puerto = puerto;
        servicio = new String[]{mac + "@" + nombre, "_raop", "_tcp", "local"};
        equipo = new String[]{"casa-panel-" + mac.toLowerCase(java.util.Locale.US), "local"};
        grupo = InetAddress.getByAddress(new byte[]{(byte) 224, 0, 0, (byte) 251});
        setDaemon(true);
    }

    /** Empieza a buscar el control remoto de este iPhone. @param id lo que mandó en DACP-ID, o null para dejar de buscar */
    void buscar(String id) {
        puertoControl = 0;
        control = id == null ? null : "iTunes_Ctrl_" + id;
    }

    /** @return el puerto del control remoto, o 0 si todavía no apareció */
    int control() { return puertoControl; }

    void terminar() {
        fin = true; // el hilo se despide y cierra solo
    }

    @Override public void run() {
        try {
            red = new MulticastSocket(null);
            red.setReuseAddress(true);
            red.bind(new InetSocketAddress(5353));
            NetworkInterface placa = NetworkInterface.getByInetAddress(ip);
            if (placa != null) red.setNetworkInterface(placa);
            red.setTimeToLive(255);
            red.joinGroup(new InetSocketAddress(grupo, 5353), placa);
            red.setSoTimeout(500);
            byte[] b = new byte[9000];
            long proximo = 0, preguntar = 0;
            int veces = 0;
            while (!fin) {
                if (ahora() >= proximo) {
                    // Unas veces seguidas al empezar y después cada un minuto.
                    mandar(todo(120), grupo, 5353);
                    proximo = ahora() + (++veces < 4 ? 1000 : 60000);
                }
                if (control != null && puertoControl == 0 && ahora() >= preguntar) {
                    mandar(consulta(control), grupo, 5353);
                    preguntar = ahora() + 1000;
                }
                DatagramPacket p = new DatagramPacket(b, b.length);
                try { red.receive(p); } catch (SocketTimeoutException e) { continue; }
                try {
                    respuesta(b, p.getLength());
                    int r = pregunta(b, p.getLength());
                    if (r > 0) {
                        mandar(todo(120), grupo, 5353);
                        if (r == 2 || p.getPort() != 5353) mandar(todo(120), p.getAddress(), p.getPort());
                    }
                } catch (RuntimeException malo) { /* paquete roto: se ignora */ }
            }
            mandar(todo(0), grupo, 5353);
        } catch (RuntimeException e) {
            // Una falla acá no tiene que cerrar el panel.
        } catch (IOException e) {
            // Se cortó el Wi-Fi: el receptor vuelve a anunciar cuando hay dirección.
        } finally {
            fin = true;
            if (red != null) red.close();
        }
    }

    private static long ahora() { return System.nanoTime() / 1000000; }

    private void mandar(byte[] d, InetAddress a, int p) throws IOException { red.send(new DatagramPacket(d, d.length, a, p)); }

    /** @return 0 si no preguntan por nosotros, 1 si hay que contestar a todos y 2 si además piden respuesta directa */
    private int pregunta(byte[] b, int n) {
        if (n < 12 || (b[2] & 0x80) != 0) return 0;
        int cuantas = u16(b, 4), i = 12, r = 0;
        while (cuantas-- > 0 && i < n) {
            StringBuilder s = new StringBuilder();
            i = nombre(b, n, i, s);
            int tipo = u16(b, i), clase = u16(b, i + 2);
            i += 4;
            String q = s.toString();
            boolean todos = tipo == CUALQUIERA;
            boolean si = (q.equalsIgnoreCase(junto(TIPO)) || q.equalsIgnoreCase(junto(TODOS))) && (tipo == PTR || todos)
                    || q.equalsIgnoreCase(junto(servicio)) && (tipo == SRV || tipo == TXTR || todos)
                    || q.equalsIgnoreCase(junto(equipo)) && (tipo == A || todos);
            if (si) r = Math.max(r, (clase & 0x8000) != 0 ? 2 : 1);
        }
        return r;
    }

    private static byte[] consulta(String nombre) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(new byte[]{0, 0, 0, 0, 0, 2, 0, 0, 0, 0, 0, 0});
        o.write(bytes(new String[]{nombre, "_dacp", "_tcp", "local"}));
        dos(o, SRV); dos(o, 1);
        o.write(bytes(new String[]{"_dacp", "_tcp", "local"}));
        dos(o, PTR); dos(o, 1);
        return o.toByteArray();
    }

    /** Busca en lo que contestan otros equipos el puerto del control remoto. */
    private void respuesta(byte[] b, int n) {
        String c = control;
        if (c == null || n < 12 || (b[2] & 0x80) == 0) return;
        String busco = junto(new String[]{c, "_dacp", "_tcp", "local"});
        int i = 12;
        for (int q = u16(b, 4); q > 0 && i < n; q--) i = nombre(b, n, i, new StringBuilder()) + 4;
        for (int r = u16(b, 6) + u16(b, 8) + u16(b, 10); r > 0 && i + 10 < n; r--) {
            StringBuilder s = new StringBuilder();
            i = nombre(b, n, i, s);
            int tipo = u16(b, i), vida = u16(b, i + 4) << 16 | u16(b, i + 6), l = u16(b, i + 8);
            i += 10;
            if (tipo == SRV && l >= 7 && vida != 0 && s.toString().equalsIgnoreCase(busco)) puertoControl = u16(b, i + 4);
            i += l;
        }
    }

    private static int u16(byte[] b, int i) { return (b[i] & 255) << 8 | b[i + 1] & 255; }

    private static String junto(String[] n) {
        StringBuilder s = new StringBuilder();
        for (String x : n) s.append(x).append('\n');
        return s.toString();
    }

    private static int nombre(byte[] b, int n, int i, StringBuilder s) {
        int sigue = -1, saltos = 0;
        while (true) {
            int l = b[i] & 255;
            if (l == 0) { i++; break; }
            if ((l & 0xc0) == 0xc0) {
                if (sigue < 0) sigue = i + 2;
                i = (l & 0x3f) << 8 | b[i + 1] & 255;
                if (++saltos > 20) throw new IllegalArgumentException();
                continue;
            }
            if (i + 1 + l > n) throw new IllegalArgumentException();
            try { s.append(new String(b, i + 1, l, "UTF-8")).append('\n'); } catch (java.io.UnsupportedEncodingException e) { throw new IllegalArgumentException(); }
            i += l + 1;
        }
        return sigue < 0 ? i : sigue;
    }

    private byte[] todo(int vida) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(new byte[]{0, 0, (byte) 0x84, 0, 0, 0, 0, 5, 0, 0, 0, 0});
        registro(o, TIPO, PTR, 1, vida, bytes(servicio));
        registro(o, TODOS, PTR, 1, vida, bytes(TIPO));
        ByteArrayOutputStream s = new ByteArrayOutputStream();
        dos(s, 0); dos(s, 0); dos(s, puerto);
        s.write(bytes(equipo));
        registro(o, servicio, SRV, 0x8001, vida, s.toByteArray());
        ByteArrayOutputStream t = new ByteArrayOutputStream();
        for (String x : TXT) { byte[] c = x.getBytes("UTF-8"); t.write(c.length); t.write(c); }
        registro(o, servicio, TXTR, 0x8001, vida, t.toByteArray());
        registro(o, equipo, A, 0x8001, vida, ip.getAddress());
        return o.toByteArray();
    }

    private static void registro(ByteArrayOutputStream o, String[] n, int tipo, int clase, int vida, byte[] d) throws IOException {
        o.write(bytes(n));
        dos(o, tipo); dos(o, clase); dos(o, 0); dos(o, vida); dos(o, d.length);
        o.write(d);
    }

    private static void dos(ByteArrayOutputStream o, int v) { o.write(v >> 8); o.write(v); }

    private static byte[] bytes(String[] n) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (String x : n) { byte[] c = x.getBytes("UTF-8"); o.write(c.length); o.write(c); }
        o.write(0);
        return o.toByteArray();
    }
}
