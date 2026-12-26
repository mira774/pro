package app.divan;

import android.content.Context;
import java.util.*;
import org.webrtc.*;

/** Общие мелочи WebRTC. */
final class Rtc {
    private static boolean ready;
    static synchronized void init(Context c) {
        if (ready) return; ready = true;
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(c.getApplicationContext()).createInitializationOptions());
    }
    static PeerConnection.RTCConfiguration config() {
        PeerConnection.RTCConfiguration r = new PeerConnection.RTCConfiguration(Collections.singletonList(
            PeerConnection.IceServer.builder(Arrays.asList("stun:stun.l.google.com:19302", "stun:stun.cloudflare.com:3478")).createIceServer()));
        r.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN;
        return r;
    }
    /** H264 вперёд: его почти везде кодирует чип, и игра меньше лагает. */
    static String preferH264(String sdp) {
        StringBuilder out = new StringBuilder(); List<String> pts = new ArrayList<>(); String[] lines = sdp.split("\r\n");
        for (String l : lines) if (l.startsWith("a=rtpmap:") && l.contains(" H264/")) pts.add(l.substring(9, l.indexOf(' ')));
        for (String l : lines) {
            if (l.startsWith("m=video") && !pts.isEmpty()) {
                List<String> p = new ArrayList<>(Arrays.asList(l.split(" "))), head = new ArrayList<>(p.subList(0, 3)), rest = new ArrayList<>(p.subList(3, p.size()));
                rest.removeAll(pts); head.addAll(pts); head.addAll(rest); l = String.join(" ", head);
            }
            out.append(l).append("\r\n");
        }
        return out.toString();
    }
    /** Звук игры, а не телефонный разговор. */
    static String richAudio(String sdp) { return sdp.replace("useinbandfec=1", "useinbandfec=1;maxaveragebitrate=96000"); }

    static void say(DataChannel c, String t) { c.send(new DataChannel.Buffer(java.nio.ByteBuffer.wrap(t.getBytes(java.nio.charset.StandardCharsets.UTF_8)), false)); }
    static abstract class Channel implements DataChannel.Observer {
        private final DataChannel c; Channel(DataChannel c) { this.c = c; }
        abstract void text(String t); void opened() { }
        @Override public void onBufferedAmountChange(long n) { }
        @Override public void onStateChange() { if (c.state() == DataChannel.State.OPEN) opened(); }
        @Override public void onMessage(DataChannel.Buffer b) { if (b.data.remaining() > 20000) return; byte[] x = new byte[b.data.remaining()]; b.data.get(x); text(new String(x, java.nio.charset.StandardCharsets.UTF_8)); }
    }
    static class Sdp implements SdpObserver {
        @Override public void onCreateSuccess(SessionDescription s) { }
        @Override public void onSetSuccess() { }
        @Override public void onCreateFailure(String e) { }
        @Override public void onSetFailure(String e) { }
    }
    static class Events implements PeerConnection.Observer {
        @Override public void onSignalingChange(PeerConnection.SignalingState s) { }
        @Override public void onIceConnectionChange(PeerConnection.IceConnectionState s) { }
        @Override public void onIceConnectionReceivingChange(boolean b) { }
        @Override public void onIceGatheringChange(PeerConnection.IceGatheringState s) { }
        @Override public void onIceCandidate(IceCandidate c) { }
        @Override public void onIceCandidatesRemoved(IceCandidate[] c) { }
        @Override public void onAddStream(MediaStream s) { }
        @Override public void onRemoveStream(MediaStream s) { }
        @Override public void onDataChannel(DataChannel d) { }
        @Override public void onRenegotiationNeeded() { }
    }
}
