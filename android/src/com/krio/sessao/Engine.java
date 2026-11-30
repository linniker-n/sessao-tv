package com.krio.sessao;

import android.content.Context;
import android.view.SurfaceView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/* Player do Sessão em cima do ExoPlayer (Media3): MKV, várias faixas de áudio, legendas embutidas. */
final class Engine {
    interface Host { void onVideoSize(int w, int h); void onCues(String text); void log(String s); }

    private final ExoPlayer exo;
    private final Host host;
    volatile boolean prepared = false, buffering = false, ended = false, playing = false;
    volatile int error = 0;
    volatile long pos = 0, dur = 0;
    private final List<Object[]> audioRefs = new ArrayList<Object[]>();
    private final List<Object[]> textRefs = new ArrayList<Object[]>();
    /* idioma de áudio que a pessoa quer (português por padrão ou o que ela escolheu no menu).
       Se o ExoPlayer trocar de faixa sozinho no meio do filme, voltamos para esse idioma. */
    private String wantAudio = "pt";
    private int fixes = 0;
    private String lastTracks = "";

    private static boolean langIs(String l, String want) {
        if (l == null || want == null) return false;
        String a = l.toLowerCase(Locale.ROOT), w = want.toLowerCase(Locale.ROOT);
        if (w.equals("pt")) return a.startsWith("pt") || a.startsWith("por") || a.equals("pob") || a.equals("ptb");
        return a.equals(w) || a.startsWith(w + "-") || a.startsWith(w + "_");
    }
    private void checkAudio(Tracks t) {
        StringBuilder sb = new StringBuilder();
        Tracks.Group want = null; int wantIdx = -1; String cur = null;
        for (Tracks.Group g : t.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
            for (int i = 0; i < g.length; i++) {
                Format f = g.getTrackFormat(i);
                boolean sel = g.isTrackSelected(i), ok = g.isTrackSupported(i);
                sb.append(f.language).append('/').append(f.sampleMimeType).append('/').append(f.channelCount)
                  .append(sel ? "*" : "").append(ok ? "" : "!").append(' ');
                if (sel) cur = f.language;
                if (want == null && ok && langIs(f.language, wantAudio)) { want = g; wantIdx = i; }
            }
        }
        String now = sb.toString().trim();
        if (!now.equals(lastTracks)) { lastTracks = now; host.log("audio faixas: " + now + " | quero " + wantAudio); }
        if (want == null || cur == null || langIs(cur, wantAudio) || fixes >= 4) return;
        fixes++;
        host.log("audio trocou sozinho para " + cur + ", voltando para " + wantAudio);
        exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon()
                .setPreferredAudioLanguages(wantAudio)
                .setOverrideForType(new TrackSelectionOverride(want.getMediaTrackGroup(), wantIdx)).build());
    }

    Engine(Context ctx, SurfaceView surface, Host h) {
        host = h;
        DefaultRenderersFactory rf = new DefaultRenderersFactory(ctx);
        rf.setEnableDecoderFallback(true);
        exo = new ExoPlayer.Builder(ctx, rf).build();
        exo.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true);
        TrackSelectionParameters p = exo.getTrackSelectionParameters().buildUpon()
                .setPreferredAudioLanguages("pt", "por")
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build();
        exo.setTrackSelectionParameters(p);
        exo.setVideoSurfaceView(surface);
        exo.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int s) {
                buffering = s == Player.STATE_BUFFERING;
                ended = s == Player.STATE_ENDED;
                if (s == Player.STATE_READY) { prepared = true; long d = exo.getDuration(); if (d > 0) dur = d; }
            }
            @Override public void onIsPlayingChanged(boolean p) { playing = p; }
            @Override public void onTracksChanged(Tracks t) { try { checkAudio(t); } catch (Exception e) { } }
            @Override public void onPlayerError(PlaybackException e) { error = 1; playing = false; host.log("erro no player: " + e.getErrorCodeName() + " " + e.getMessage()); }
            @Override public void onVideoSizeChanged(VideoSize v) {
                int w = v.width, hh = v.height;
                if (v.pixelWidthHeightRatio > 0 && v.pixelWidthHeightRatio != 1f) w = Math.round(w * v.pixelWidthHeightRatio);
                host.onVideoSize(w, hh);
            }
            @Override public void onCues(CueGroup g) {
                StringBuilder sb = new StringBuilder();
                for (Cue c : g.cues) { if (c.text != null) { if (sb.length() > 0) sb.append('\n'); sb.append(c.text); } }
                host.onCues(sb.toString());
            }
        });
    }

    void start(String url, long startMs) {
        prepared = false; ended = false; error = 0; buffering = true; playing = false; pos = startMs; dur = 0;
        wantAudio = "pt"; fixes = 0; lastTracks = "";
        exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon()
                .setPreferredAudioLanguages("pt", "por").clearOverridesOfType(C.TRACK_TYPE_AUDIO).build());
        exo.setMediaItem(MediaItem.fromUri(url), Math.max(0, startMs));
        exo.prepare();
        exo.setPlayWhenReady(true);
    }
    void tick() { try { pos = exo.getCurrentPosition(); long d = exo.getDuration(); if (d > 0) dur = d; } catch (Exception e) { } }
    void pause() { exo.setPlayWhenReady(false); }
    void resume() { if (ended) exo.seekTo(0); exo.setPlayWhenReady(true); ended = false; }
    void seek(long ms) { exo.seekTo(Math.max(0, ms)); pos = ms; ended = false; }
    void stop() { exo.stop(); exo.clearMediaItems(); prepared = false; playing = false; buffering = false; host.onCues(""); }
    void release() { try { exo.release(); } catch (Exception e) { } }
    boolean active() { return exo.getPlaybackState() != Player.STATE_IDLE; }

    private static String lang(String l) {
        if (l == null || l.length() == 0 || "und".equals(l)) return "";
        try {
            String n = new Locale(l).getDisplayLanguage(new Locale("pt", "BR"));
            if (n != null && n.length() > 0 && !n.equalsIgnoreCase(l)) {
                n = n.substring(0, 1).toUpperCase(new Locale("pt", "BR")) + n.substring(1);
                if (l.toLowerCase().startsWith("pt") && l.toLowerCase().contains("br")) n += " (BR)";
                return n;
            }
        } catch (Exception e) { }
        return l.toUpperCase();
    }
    private static String codec(Format f) {
        String m = f.sampleMimeType == null ? "" : f.sampleMimeType;
        String c = m.contains("eac3") ? "Dolby Digital+" : m.contains("ac3") ? "Dolby Digital" : m.contains("ac4") ? "Dolby AC-4"
                : m.contains("true-hd") ? "Dolby TrueHD" : m.contains("dts") ? "DTS" : m.contains("mp4a") ? "AAC"
                : m.contains("opus") ? "Opus" : m.contains("vorbis") ? "Vorbis" : m.contains("flac") ? "FLAC" : m.contains("mpeg") ? "MP3" : "";
        if (f.channelCount == 6) c += " 5.1"; else if (f.channelCount == 8) c += " 7.1"; else if (f.channelCount == 2) c += " estéreo";
        return c.trim();
    }
    private static String esc(String s) { return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "'"); }

    /* lista as faixas de um tipo como JSON e guarda as referências para escolher depois */
    private String list(int type, List<Object[]> refs) {
        refs.clear();
        StringBuilder sb = new StringBuilder("[");
        try {
            Tracks t = exo.getCurrentTracks();
            for (Tracks.Group g : t.getGroups()) {
                if (g.getType() != type) continue;
                for (int i = 0; i < g.length; i++) {
                    Format f = g.getTrackFormat(i);
                    String name = f.label != null && f.label.length() > 0 ? f.label : lang(f.language);
                    if (name.length() == 0) name = (type == C.TRACK_TYPE_AUDIO ? "Faixa " : "Legenda ") + (refs.size() + 1);
                    if (type == C.TRACK_TYPE_AUDIO) { String c = codec(f); if (c.length() > 0) name += " · " + c; }
                    boolean ok = g.isTrackSupported(i);
                    if (!ok) name += " (a TV não suporta)";
                    if (refs.size() > 0) sb.append(',');
                    sb.append("{\"i\":").append(refs.size()).append(",\"lang\":\"").append(esc(f.language)).append("\",\"label\":\"").append(esc(name))
                      .append("\",\"on\":").append(g.isTrackSelected(i)).append(",\"ok\":").append(ok).append('}');
                    refs.add(new Object[]{g, Integer.valueOf(i)});
                }
            }
        } catch (Exception e) { }
        return sb.append(']').toString();
    }
    String audioJson() { return list(C.TRACK_TYPE_AUDIO, audioRefs); }
    String textJson() { return list(C.TRACK_TYPE_TEXT, textRefs); }

    private void pick(List<Object[]> refs, int i, int type) {
        if (i < 0 || i >= refs.size()) return;
        Tracks.Group g = (Tracks.Group) refs.get(i)[0];
        int idx = ((Integer) refs.get(i)[1]).intValue();
        exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(type, false)
                .setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), idx)).build());
    }
    void selectAudio(int i) {
        if (i >= 0 && i < audioRefs.size()) {
            Tracks.Group g = (Tracks.Group) audioRefs.get(i)[0];
            String l = g.getTrackFormat(((Integer) audioRefs.get(i)[1]).intValue()).language;
            wantAudio = (l == null || l.length() == 0 || "und".equals(l)) ? null : l; fixes = 0;
            host.log("audio escolhido: " + l);
        }
        pick(audioRefs, i, C.TRACK_TYPE_AUDIO);
    }
    void selectText(int i) {
        if (i < 0) { exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()); host.onCues(""); return; }
        pick(textRefs, i, C.TRACK_TYPE_TEXT);
    }
}
