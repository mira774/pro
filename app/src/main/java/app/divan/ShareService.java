package app.divan;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.media.AudioAttributes;
import android.media.projection.*;
import android.os.*;
import java.util.*;
import org.json.*;
import org.webrtc.*;
import org.webrtc.audio.JavaAudioDeviceModule;

/** Показ экрана: живёт в фоне, пока ты играешь. */
public class ShareService extends Service implements Signal.Listener {
    static ShareService now; static Runnable onChange = () -> { };
    static final int MAX = 3;
    final Handler ui = new Handler(Looper.getMainLooper());
    String code; boolean online, micAllowed;
    final GameSound sound = new GameSound();
    private final Map<String, Peer> peers = new HashMap<>();
    private Signal signal; private EglBase egl; private PeerConnectionFactory factory; private JavaAudioDeviceModule adm;
    private MediaProjection projection; private ScreenSource screen; private VideoSource vs; private VideoTrack video; private AudioSource as; private AudioTrack audio;

    final class Peer { String id, sid, name, offer; boolean answered, live; PeerConnection pc; DataChannel ch; }
    String driver;   // кому сейчас выдано управление; по умолчанию никому

    @Override public IBinder onBind(Intent i) { return null; }
    @Override public int onStartCommand(Intent i, int f, int id) {
        if (i == null || "stop".equals(i.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if ("take".equals(i.getAction())) { if (now != null) now.give(null); else stopSelf(); return START_NOT_STICKY; }
        if (now != null) return START_NOT_STICKY;
        now = this; code = i.getStringExtra("code"); micAllowed = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        Notification n = notice();
        if (Build.VERSION.SDK_INT >= 30) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION | (micAllowed ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0));
        else if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else startForeground(1, n);
        try { begin(i.getParcelableExtra("data")); } catch (RuntimeException e) { android.util.Log.e("Divan", "start", e); stopSelf(); }
        onChange.run(); return START_NOT_STICKY;
    }
    private Notification notice() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) { getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("share", "Показ экрана", NotificationManager.IMPORTANCE_LOW)); b = new Notification.Builder(this, "share"); } else b = new Notification.Builder(this);
        Peer d = driver == null ? null : peers.get(driver);
        b.setSmallIcon(android.R.drawable.presence_video_online).setContentTitle(d == null ? "Друзья видят твой экран" : d.name + " управляет телефоном").setContentText("Код " + code).setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        if (d != null) b.addAction(action("Забрать управление", "take", 2));
        return b.addAction(action("Остановить показ", "stop", 1)).build();
    }
    private Notification.Action action(String title, String act, int id) { return new Notification.Action.Builder(null, title, PendingIntent.getService(this, id, new Intent(this, ShareService.class).setAction(act), PendingIntent.FLAG_IMMUTABLE)).build(); }
    List<Peer> watching() { List<Peer> l = new ArrayList<>(); for (Peer p : peers.values()) if (p.live) l.add(p); return l; }
    void give(String id) {
        driver = id; for (Peer p : peers.values()) tell(p);
        getSystemService(NotificationManager.class).notify(1, notice()); onChange.run();
    }
    private void tell(Peer p) { if (p.ch != null && p.ch.state() == DataChannel.State.OPEN) Rtc.say(p.ch, p.id.equals(driver) ? "on" : "off"); }
    private void touch(Peer p, String t) {   // чужие касания не проходят
        if (now != this || p.pc == null || !p.id.equals(driver) || peers.get(p.id) != p || ControlService.now == null) return;
        try { ControlService.now.play(new JSONObject(t)); } catch (JSONException ignored) { }
    }
    private void begin(Intent data) {
        projection = getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK, data);
        projection.registerCallback(new MediaProjection.Callback() { @Override public void onStop() { stopSelf(); } }, ui);
        Rtc.init(this); egl = EglBase.create();
        AudioAttributes.Builder at = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH);
        if (Build.VERSION.SDK_INT >= 29) at.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE);
        sound.projection = projection;
        adm = JavaAudioDeviceModule.builder(this).setInputSampleRate(48000).setAudioAttributes(at.build()).setAudioBufferCallback(sound).createAudioDeviceModule();
        factory = PeerConnectionFactory.builder().setAudioDeviceModule(adm).setVideoEncoderFactory(new DefaultVideoEncoderFactory(egl.getEglBaseContext(), true, true))
            .setVideoDecoderFactory(new DefaultVideoDecoderFactory(egl.getEglBaseContext())).createPeerConnectionFactory();
        vs = factory.createVideoSource(false); video = factory.createVideoTrack("screen", vs); screen = new ScreenSource(this, projection, egl, vs.getCapturerObserver());
        if (micAllowed) {   // шумодав WebRTC портит музыку, поэтому выключен; микрофон чистит сам телефон
            MediaConstraints c = new MediaConstraints();
            for (String k : new String[]{"googEchoCancellation", "googNoiseSuppression", "googAutoGainControl", "googHighpassFilter"}) c.mandatory.add(new MediaConstraints.KeyValuePair(k, "false"));
            as = factory.createAudioSource(c); audio = factory.createAudioTrack("sound", as);
        }
        signal = new Signal(code, this);
    }
    String people() { StringBuilder s = new StringBuilder(); for (Peer p : peers.values()) if (p.live) s.append(s.length() > 0 ? ", " : "").append(p.name); return s.toString(); }

    @Override public void onOnline(boolean on) { ui.post(() -> { online = on; onChange.run(); }); }
    @Override public void onMessage(String t) { ui.post(() -> { try { handle(new JSONObject(t)); } catch (JSONException ignored) { } }); }
    private void handle(JSONObject m) throws JSONException {
        if (now != this) return;
        String type = m.getString("t"), id = m.optString("v"), sid = m.optString("s"); Peer p = peers.get(id);
        if (type.equals("hello")) {
            if (p != null && p.sid.equals(sid)) { if (p.offer != null && !p.answered) offer(p); return; }
            if (p != null) drop(p); else if (peers.size() >= MAX) { signal.send(new JSONObject().put("t", "full").put("v", id).toString()); return; }
            String name = m.optString("n", "Друг"); connect(id, sid, name.substring(0, Math.min(20, name.length())));
        }
        if (p == null || !p.sid.equals(sid)) return;
        if (type.equals("answer") && !p.answered) { p.answered = true; p.pc.setRemoteDescription(new Rtc.Sdp(), new SessionDescription(SessionDescription.Type.ANSWER, Rtc.richAudio(m.getString("d")))); }
        if (type.equals("bye")) drop(p);
    }
    private void offer(Peer p) { try { signal.send(new JSONObject().put("t", "offer").put("v", p.id).put("s", p.sid).put("d", p.offer).toString()); } catch (JSONException ignored) { } }
    private void drop(Peer p) { if (peers.get(p.id) == p) peers.remove(p.id); boolean was = p.id.equals(driver); if (p.ch != null) { p.ch.unregisterObserver(); p.ch.dispose(); p.ch = null; } if (p.pc != null) { PeerConnection x = p.pc; p.pc = null; x.dispose(); } if (was && now == this) give(null); else onChange.run(); }
    private void connect(String id, String sid, String name) {
        Peer p = new Peer(); p.id = id; p.sid = sid; p.name = name; peers.put(id, p);
        Runnable ready = () -> { if (p.pc != null && p.offer == null && p.pc.getLocalDescription() != null) { p.offer = p.pc.getLocalDescription().description; offer(p); } };
        p.pc = factory.createPeerConnection(Rtc.config(), new Rtc.Events() {
            @Override public void onIceGatheringChange(PeerConnection.IceGatheringState s) { if (s == PeerConnection.IceGatheringState.COMPLETE) ui.post(ready); }
            @Override public void onConnectionChange(PeerConnection.PeerConnectionState s) { ui.post(() -> {
                if (p.pc == null) return;
                p.live = s == PeerConnection.PeerConnectionState.CONNECTED;
                if (p.live) { screen.poke(); ui.postDelayed(() -> { if (screen != null) screen.poke(); }, 1200); }
                if (s == PeerConnection.PeerConnectionState.FAILED) drop(p); onChange.run(); }); }
        });
        if (p.pc == null) { peers.remove(id); return; }
        RtpSender v = p.pc.addTrack(video, Collections.singletonList("s")); if (audio != null) p.pc.addTrack(audio, Collections.singletonList("s"));
        else p.pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, new RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY));
        PeerConnection pc = p.pc; DataChannel ch = p.ch = pc.createDataChannel("touch", new DataChannel.Init());
        if (ch != null) ch.registerObserver(new Rtc.Channel(ch) { @Override void text(String t) { ui.post(() -> touch(p, t)); } @Override void opened() { ui.post(() -> tell(p)); } });
        pc.createOffer(new Rtc.Sdp() { @Override public void onCreateSuccess(SessionDescription s) { ui.post(() -> { if (p.pc != pc) return;
            pc.setLocalDescription(new Rtc.Sdp() { @Override public void onSetSuccess() { ui.post(() -> { if (p.pc != pc) return;
                RtpParameters r = v.getParameters(); for (RtpParameters.Encoding e : r.encodings) { e.maxBitrateBps = 4_000_000; e.maxFramerate = 30; }
                r.degradationPreference = RtpParameters.DegradationPreference.BALANCED; v.setParameters(r); pc.setBitrate(300_000, 1_500_000, 4_500_000); }); } },
                new SessionDescription(s.type, Rtc.preferH264(s.description))); }); } }, new MediaConstraints());
        ui.postDelayed(ready, 2500);
        ui.postDelayed(() -> { if (peers.get(id) == p && !p.live) drop(p); }, 40000);
    }
    @Override public void onDestroy() {
        if (now == this) {
            now = null;
            if (signal != null) { try { signal.send(new JSONObject().put("t", "end").toString()); } catch (JSONException ignored) { } Signal s = signal; ui.postDelayed(s::close, 1500); }
            for (Peer p : new ArrayList<>(peers.values())) drop(p);
            sound.close(); if (screen != null) screen.stop(); screen = null;
            if (video != null) video.dispose(); if (vs != null) vs.dispose(); if (audio != null) audio.dispose(); if (as != null) as.dispose();
            if (factory != null) factory.dispose(); if (adm != null) adm.release(); if (egl != null) egl.release(); if (projection != null) projection.stop();
        }
        onChange.run(); super.onDestroy();
    }
}
