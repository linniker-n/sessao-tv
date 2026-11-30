package com.krio.sessao;

import android.content.Context;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;

/* Lê só pedaços do começo do arquivo (Range HTTP), acha a lista de faixas (MKV/WebM ou MP4)
   e diz quais faixas de áudio existem e em que idioma, sem tocar nada.
   É bem mais leve que abrir o arquivo num extrator: baixa uns 512 KB e pronto. */
final class Probe {
    static final int CHUNK = 512 * 1024;
    static final Charset U8 = Charset.forName("UTF-8");

    static final class Buf { byte[] b; long off; long total = -1; }

    static final class Tr { String lang = null, name = "", codec = ""; }

    private static String esc(String s) {
        if (s == null) return "";
        StringBuilder o = new StringBuilder();
        for (char c : s.toCharArray()) { if (c == '"' || c == '\\') o.append('\''); else if (c >= 32) o.append(c); }
        return o.toString();
    }

    static Buf get(String url, long from, int len, long deadline) throws Exception {
        String u = url;
        for (int hop = 0; hop < 6; hop++) {
            int left = (int) Math.max(1500, deadline - System.currentTimeMillis());
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(Math.min(6000, left));
            c.setReadTimeout(Math.min(7000, left));
            c.setRequestProperty("Range", "bytes=" + from + "-" + (from + len - 1));
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12) SessaoTV");
            c.setRequestProperty("Accept-Encoding", "identity");
            try {
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null) throw new Exception("redirect sem destino");
                    u = new URL(new URL(u), loc).toString();
                    continue;
                }
                if (code != 206 && !(code == 200 && from == 0)) throw new Exception("http " + code);
                Buf r = new Buf(); r.off = from;
                String cr = c.getHeaderField("Content-Range");
                if (cr != null && cr.indexOf('/') > 0) { try { r.total = Long.parseLong(cr.substring(cr.indexOf('/') + 1).trim()); } catch (Exception e) { } }
                else if (code == 200) r.total = c.getContentLengthLong();
                byte[] b = new byte[len]; int n = 0;
                InputStream in = c.getInputStream();
                while (n < len) {
                    if (System.currentTimeMillis() > deadline) break;
                    int k = in.read(b, n, len - n); if (k < 0) break; n += k;
                }
                if (n < len) { byte[] b2 = new byte[n]; System.arraycopy(b, 0, b2, 0, n); b = b2; }
                r.b = b; return r;
            } finally { c.disconnect(); }
        }
        throw new Exception("redirecionamentos demais");
    }

    /* ---------------- Matroska / WebM ---------------- */
    static int idLen(int b0) { for (int i = 0; i < 4; i++) if ((b0 & (0x80 >> i)) != 0) return i + 1; return -1; }
    static int szLen(int b0) { for (int i = 0; i < 8; i++) if ((b0 & (0x80 >> i)) != 0) return i + 1; return -1; }
    /* devolve {id, tamanho dos dados, início dos dados} ou null se faltar byte */
    static long[] el(byte[] b, int p) {
        if (p >= b.length) return null;
        int il = idLen(b[p] & 0xff); if (il < 0 || p + il > b.length) return null;
        long id = 0; for (int i = 0; i < il; i++) id = (id << 8) | (b[p + i] & 0xff);
        int q = p + il; if (q >= b.length) return null;
        int sl = szLen(b[q] & 0xff); if (sl < 0 || q + sl > b.length) return null;
        long sz = (b[q] & 0xff) & (0xff >> sl); boolean all = sz == (0xff >> sl);
        for (int i = 1; i < sl; i++) { int x = b[q + i] & 0xff; sz = (sz << 8) | x; if (x != 0xff) all = false; }
        return new long[]{id, all ? -1 : sz, q + sl};
    }
    static long uint(byte[] b, int p, int n) { long v = 0; for (int i = 0; i < n && p + i < b.length; i++) v = (v << 8) | (b[p + i] & 0xff); return v; }
    static String str(byte[] b, int p, int n) {
        n = Math.max(0, Math.min(n, b.length - p)); int e = p; while (e < p + n && b[e] != 0) e++;
        return new String(b, p, e - p, U8).trim();
    }

    static java.util.List<Tr> mkvTracks(byte[] b, int p, int end) {
        java.util.List<Tr> out = new java.util.ArrayList<>();
        end = Math.min(end, b.length);
        while (p < end) {
            long[] e = el(b, p); if (e == null || e[1] < 0) break;
            int ds = (int) e[2], de = (int) Math.min(end, e[2] + e[1]);
            if (e[0] == 0xAE) {
                Tr t = new Tr(); long type = 0; String bcp = null; int q = ds;
                while (q < de) {
                    long[] f = el(b, q); if (f == null || f[1] < 0) break;
                    int fs = (int) f[2], fl = (int) f[1];
                    if (f[0] == 0x83) type = uint(b, fs, fl);
                    else if (f[0] == 0x86) t.codec = str(b, fs, fl);
                    else if (f[0] == 0x22B59C) t.lang = str(b, fs, fl);
                    else if (f[0] == 0x22B59D) bcp = str(b, fs, fl);
                    else if (f[0] == 0x536E) t.name = str(b, fs, fl);
                    q = fs + fl;
                }
                if (bcp != null && bcp.length() > 0) t.lang = bcp;
                if (type == 2) out.add(t);
            }
            p = de;
        }
        return out;
    }

    static String mkv(String url, Buf r, long deadline) throws Exception {
        byte[] b = r.b;
        long[] h = el(b, 0); if (h == null) throw new Exception("mkv curto");
        int p = (int) (h[2] + h[1]);
        long[] seg = el(b, p); if (seg == null || seg[0] != 0x18538067) throw new Exception("mkv sem segmento");
        long segStart = seg[2]; p = (int) segStart;
        long tracksAt = -1;
        while (p < b.length) {
            long[] e = el(b, p); if (e == null) break;
            if (e[0] == 0x1654AE6B) {
                if (e[1] >= 0 && e[2] + e[1] <= b.length) return json(mkvTracks(b, (int) e[2], (int) (e[2] + e[1])), "mkv");
                tracksAt = p; break;
            }
            if (e[0] == 0x114D9B74 && e[1] > 0) { /* SeekHead: onde fica o Tracks */
                int q = (int) e[2], qe = (int) Math.min(b.length, e[2] + e[1]);
                while (q < qe) {
                    long[] s = el(b, q); if (s == null || s[1] < 0) break;
                    if (s[0] == 0x4DBB) {
                        long sid = 0, spos = -1; int k = (int) s[2], ke = (int) Math.min(qe, s[2] + s[1]);
                        while (k < ke) { long[] f = el(b, k); if (f == null || f[1] < 0) break;
                            if (f[0] == 0x53AB) sid = uint(b, (int) f[2], (int) f[1]); else if (f[0] == 0x53AC) spos = uint(b, (int) f[2], (int) f[1]);
                            k = (int) (f[2] + f[1]); }
                        if (sid == 0x1654AE6B && spos >= 0) tracksAt = segStart + spos;
                    }
                    q = (int) (s[2] + s[1]);
                }
            }
            if (e[0] == 0x1F43B675 || e[1] < 0) break; /* chegou nos clusters */
            long nx = e[2] + e[1]; if (nx >= b.length) break;
            p = (int) nx;
        }
        if (tracksAt < 0) throw new Exception("mkv sem lista de faixas no começo");
        Buf t = get(url, tracksAt, 256 * 1024, deadline);
        long[] e = el(t.b, 0); if (e == null || e[0] != 0x1654AE6B) throw new Exception("mkv tracks não encontrado");
        return json(mkvTracks(t.b, (int) e[2], (int) Math.min(t.b.length, e[2] + Math.max(0, e[1]))), "mkv-seek");
    }

    /* ---------------- MP4 / MOV ---------------- */
    static int u32(byte[] b, int p) { return ((b[p] & 0xff) << 24) | ((b[p + 1] & 0xff) << 16) | ((b[p + 2] & 0xff) << 8) | (b[p + 3] & 0xff); }
    static String typ(byte[] b, int p) { return new String(b, p, 4, U8); }

    static void mp4Box(byte[] b, int p, int end, java.util.List<Tr> out, Tr cur, String[] hdlr) {
        while (p + 8 <= end) {
            long sz = u32(b, p) & 0xffffffffL; String t = typ(b, p + 4); int hs = 8;
            if (sz == 1 && p + 16 <= end) { sz = ((long) u32(b, p + 8) << 32) | (u32(b, p + 12) & 0xffffffffL); hs = 16; }
            else if (sz == 0) sz = end - p;
            if (sz < hs) break;
            int ds = p + hs, de = (int) Math.min(end, p + sz);
            if (t.equals("trak")) {
                Tr tr = new Tr(); String[] hd = {""};
                mp4Box(b, ds, de, out, tr, hd);
                if (hd[0].equals("soun")) out.add(tr);
            } else if (t.equals("mdia") || t.equals("minf") || t.equals("stbl") || t.equals("udta")) {
                mp4Box(b, ds, de, out, cur, hdlr);
            } else if (t.equals("mdhd") && cur != null && ds + 4 <= de) {
                int v = b[ds] & 0xff; int lp = ds + 4 + (v == 1 ? 28 : 16);
                if (lp + 2 <= de) {
                    int L = ((b[lp] & 0xff) << 8) | (b[lp + 1] & 0xff);
                    char c1 = (char) (((L >> 10) & 31) + 0x60), c2 = (char) (((L >> 5) & 31) + 0x60), c3 = (char) ((L & 31) + 0x60);
                    if (cur.lang == null) cur.lang = "" + c1 + c2 + c3;
                }
            } else if (t.equals("elng") && cur != null && ds + 4 < de) {
                cur.lang = str(b, ds + 4, de - ds - 4);
            } else if (t.equals("hdlr") && cur != null && ds + 12 <= de) {
                hdlr[0] = typ(b, ds + 8);
                if (de - ds > 24) { String nm = str(b, ds + 24, de - ds - 24); if (nm.length() > 0 && !nm.toLowerCase().contains("handler")) cur.name = nm; }
            } else if (t.equals("stsd") && cur != null && ds + 16 <= de) {
                cur.codec = typ(b, ds + 12);
            } else if (t.equals("name") && cur != null && ds < de) {
                cur.name = str(b, ds, de - ds);
            }
            p = (int) Math.min((long) end, p + sz);
        }
    }

    static String mp4(String url, Buf r, long deadline) throws Exception {
        Buf cur = r; long pos = 0;
        for (int guard = 0; guard < 8; guard++) {
            int p = (int) (pos - cur.off);
            if (p < 0 || p + 16 > cur.b.length) { cur = get(url, pos, 64 * 1024, deadline); p = 0; if (cur.b.length < 16) break; }
            long sz = u32(cur.b, p) & 0xffffffffL; String t = typ(cur.b, p + 4);
            if (sz == 1) sz = ((long) u32(cur.b, p + 8) << 32) | (u32(cur.b, p + 12) & 0xffffffffL);
            else if (sz == 0) sz = (cur.total > 0 ? cur.total : Long.MAX_VALUE) - pos;
            if (sz < 8) break;
            if (t.equals("moov")) {
                if (sz > 16L * 1024 * 1024) throw new Exception("moov grande demais");
                if (p + sz > cur.b.length) { cur = get(url, pos, (int) sz, deadline); p = 0; }
                java.util.List<Tr> out = new java.util.ArrayList<>();
                mp4Box(cur.b, p + 8, (int) Math.min(cur.b.length, p + sz), out, null, null);
                return json(out, "mp4");
            }
            pos += sz;
            if (cur.total > 0 && pos >= cur.total) break;
        }
        throw new Exception("mp4 sem moov");
    }

    static String json(java.util.List<Tr> ts, String how) {
        StringBuilder sb = new StringBuilder("{\"ok\":true,\"how\":\"" + how + "\",\"audio\":[");
        for (int i = 0; i < ts.size(); i++) {
            Tr t = ts.get(i); if (i > 0) sb.append(',');
            sb.append("{\"lang\":\"").append(esc(t.lang == null ? "" : t.lang)).append("\",\"set\":").append(t.lang != null)
              .append(",\"name\":\"").append(esc(t.name)).append("\",\"codec\":\"").append(esc(t.codec)).append("\"}");
        }
        return sb.append("]}").toString();
    }

    static String audio(Context ctx, String url) {
        long t0 = System.currentTimeMillis(), deadline = t0 + 10000;
        try {
            Buf r = get(url, 0, CHUNK, deadline);
            byte[] b = r.b; String res;
            if (b.length >= 4 && (b[0] & 0xff) == 0x1A && (b[1] & 0xff) == 0x45 && (b[2] & 0xff) == 0xDF && (b[3] & 0xff) == 0xA3) res = mkv(url, r, deadline);
            else if (b.length >= 12 && (typ(b, 4).equals("ftyp") || typ(b, 4).equals("moov") || typ(b, 4).equals("free") || typ(b, 4).equals("wide"))) res = mp4(url, r, deadline);
            else return "{\"ok\":false,\"err\":\"formato desconhecido\",\"ms\":" + (System.currentTimeMillis() - t0) + "}";
            return res.substring(0, res.length() - 1) + ",\"ms\":" + (System.currentTimeMillis() - t0) + "}";
        } catch (Throwable t) {
            return "{\"ok\":false,\"err\":\"" + esc(String.valueOf(t)) + "\",\"ms\":" + (System.currentTimeMillis() - t0) + "}";
        }
    }
}
