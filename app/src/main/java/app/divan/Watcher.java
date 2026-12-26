package app.divan;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.*;
import java.util.*;
import org.json.*;
import org.webrtc.*;
import org.webrtc.audio.JavaAudioDeviceModule;

/** Зритель: стучится по коду, получает картинку и звук, может говорить. */
final class Watcher implements Signal.Listener {
    interface View { void state(String text); void control(boolean on); }
    private final Handler ui = new Handler(Looper.getMainLooper()); private final View view; private final String name, id = UUID.randomUUID().toString();
    final EglBase egl = EglBase.create(); private final JavaAudioDeviceModule adm; private final PeerConnectionFactory factory; private final VideoSink sink; private final Signal signal;
    private DataChannel ch; private boolean driving; private PeerConnection pc; private String sid = UUID.randomUUID().toString(), answer; private RtpSender voice; private AudioSource as; private AudioTrack mic; private boolean micOn, dead, live, online; private int tries;

    Watcher(Context c, String code, String name, VideoSink sink, View view) {
        this.view = view; this.name = name; this.sink = sink; Rtc.init(c);
        adm = JavaAudioDeviceModule.builder(c).setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()).createAudioDeviceModule();
        factory = PeerConnectionFactory.builder().setAudioDeviceModule(adm).setVideoEncoderFactory(new DefaultVideoEncoderFactory(egl.getEglBaseContext(), true, true))
            .setVideoDecoderFactory(new DefaultVideoDecoderFactory(egl.getEglBaseContext())).createPeerConnectionFactory();
        view.state("Подключаюсь…"); signal = new Signal(code, this); ui.postDelayed(this::knock, 500);
    }
    private void send(String t, String d) { try { signal.send(new JSONObject().put("t", t).put("v", id).put("s", sid).put("n", name).putOpt("d", d).toString()); } catch (JSONException ignored) { } }
    private void knock() {
        if (dead) return;
        if (!live) {
            if (answer != null) send("answer", answer); else if (pc == null) send("hello", null);
            if (online && ++tries == 7 && pc == null) view.state("Друга пока нет. Проверь код и что он нажал «Показывать».");
            if (tries > 0 && tries % 12 == 0 && pc != null) { reset(); view.state("Напрямую соединиться не вышло, пробую ещё. Помогает общий Wi-Fi или смена сети у одного из вас."); }
        }
        ui.postDelayed(this::knock, 2500);
    }
    private void reset() { live = false; answer = null; voice = null; driving = false; view.control(false); if (ch != null) { ch.unregisterObserver(); ch.dispose(); ch = null; } sid = UUID.randomUUID().toString(); if (pc != null) { PeerConnection x = pc; pc = null; x.dispose(); } }
    @Override public void onOnline(boolean on) { ui.post(() -> { online = on; }); }
    @Override public void onMessage(String t) { ui.post(() -> { try { handle(new JSONObject(t)); } catch (JSONException ignored) { } }); }
    private void handle(JSONObject m) throws JSONException {
        if (dead) return; String type = m.getString("t");
        if (type.equals("end")) { reset(); tries = 0; view.state("Друг закончил показ."); return; }
        if (!id.equals(m.optString("v"))) return;
        if (type.equals("full")) view.state("Мест нет: уже смотрят " + ShareService.MAX + " человека.");
        if (type.equals("offer") && pc == null && sid.equals(m.optString("s"))) accept(m.getString("d"));
    }
    private void accept(String sdp) {
        tries = 1;
        PeerConnection[] me = new PeerConnection[1];
        Runnable ready = () -> { if (pc != null && pc == me[0] && answer == null && pc.getLocalDescription() != null) { answer = pc.getLocalDescription().description; send("answer", answer); } };
        pc = me[0] = factory.createPeerConnection(Rtc.config(), new Rtc.Events() {
            @Override public void onIceGatheringChange(PeerConnection.IceGatheringState s) { if (s == PeerConnection.IceGatheringState.COMPLETE) ui.post(ready); }
            @Override public void onDataChannel(DataChannel d) { ui.post(() -> { if (dead || pc == null || pc != me[0]) return; ch = d; d.registerObserver(new Rtc.Channel(d) { @Override void text(String t) { ui.post(() -> { if (ch == d) { driving = t.equals("on"); view.control(driving); } }); } }); }); }
            @Override public void onTrack(RtpTransceiver t) { MediaStreamTrack k = t.getReceiver().track(); if (k instanceof VideoTrack) ((VideoTrack) k).addSink(sink); }
            @Override public void onConnectionChange(PeerConnection.PeerConnectionState s) { ui.post(() -> { if (pc == null || pc != me[0]) return;
                if (s == PeerConnection.PeerConnectionState.CONNECTED) { live = true; tries = 0; view.state(null); }
                if (s == PeerConnection.PeerConnectionState.DISCONNECTED) view.state("Связь прервалась…");
                if (s == PeerConnection.PeerConnectionState.FAILED) { reset(); view.state("Подключаюсь снова…"); } }); }
        });
        if (pc == null) return; PeerConnection p = pc;
        p.setRemoteDescription(new Rtc.Sdp() { @Override public void onSetSuccess() { ui.post(() -> { if (pc != p) return;
            for (RtpTransceiver t : p.getTransceivers()) if (t.getMediaType() == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO) { t.setDirection(RtpTransceiver.RtpTransceiverDirection.SEND_RECV); voice = t.getSender(); if (micOn) voice.setTrack(mic, false); }
            p.createAnswer(new Rtc.Sdp() { @Override public void onCreateSuccess(SessionDescription s) { ui.post(() -> { if (pc == p) p.setLocalDescription(new Rtc.Sdp(), s); }); } }, new MediaConstraints());
            ui.postDelayed(ready, 2500); }); } }, new SessionDescription(SessionDescription.Type.OFFER, sdp));
    }
    void drive(String json) { if (driving && ch != null && ch.state() == DataChannel.State.OPEN) Rtc.say(ch, json); }
    void mic(boolean on) { micOn = on; if (on && mic == null) { as = factory.createAudioSource(new MediaConstraints()); mic = factory.createAudioTrack("voice", as); } if (voice != null) voice.setTrack(on ? mic : null, false); }
    void close() { if (dead) return; send("bye", null); dead = true; ui.removeCallbacksAndMessages(null); reset(); ui.postDelayed(signal::close, 1500); if (mic != null) mic.dispose(); if (as != null) as.dispose(); factory.dispose(); adm.release(); }
}
