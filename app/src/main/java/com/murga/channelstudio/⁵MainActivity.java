package com.murga.channelstudio;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.*;
import android.media.*;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.*;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    static final int W = 720, H = 1280, FPS = 10;
    SharedPreferences prefs;
    TextToSpeech tts;
    ArrayList<String> topics = new ArrayList<>();
    EditText key, model, newTopic;
    Spinner spinner;
    TextView status;
    VideoView video;
    Button make, save, remove;
    File result;

    interface Feed { long[] fill(MediaCodec c, int i); }

    static class Track {
        MediaFormat format;
        ArrayList<ByteBuffer> data = new ArrayList<>();
        ArrayList<MediaCodec.BufferInfo> info = new ArrayList<>();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("s", MODE_PRIVATE);
        tts = new TextToSpeech(this, s -> {});
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 32, 32, 32);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        key = field(root, "Gemini API key", prefs.getString("key", ""));
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        model = field(root, "Model", prefs.getString("model", "gemini-3.8-flash"));
        String saved = prefs.getString("topics", "Darawni kahaniyan\nSpace ke haqaiq\nTareekh ke raaz");
        topics.addAll(Arrays.asList(saved.split("\n")));
        spinner = new Spinner(this);
        root.addView(spinner);
        showTopics();
        newTopic = field(root, "Naya topic", "");
        button(root, "Topic add karein").setOnClickListener(v -> {
            String t = newTopic.getText().toString().trim();
            if (t.isEmpty()) return;
            if (topics.size() >= 10) { status.setText("10 topics ki limit hai"); return; }
            topics.add(t);
            newTopic.setText("");
            showTopics();
            spinner.setSelection(topics.size() - 1);
        });
        button(root, "Chuna hua topic hatayein").setOnClickListener(v -> {
            if (topics.size() < 2) return;
            topics.remove(spinner.getSelectedItemPosition());
            showTopics();
        });
        make = button(root, "Video banayein");
        make.setOnClickListener(v -> start());
        status = new TextView(this);
        status.setTextSize(16);
        status.setTextIsSelectable(true);
        root.addView(status);
        video = new VideoView(this);
        root.addView(video, new LinearLayout.LayoutParams(-1, 900));
        video.setMediaController(new MediaController(this));
        save = button(root, "Download");
        save.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("video/mp4");
            i.putExtra(Intent.EXTRA_TITLE, "short_" + System.currentTimeMillis() + ".mp4");
            startActivityForResult(i, 1);
        });
        remove = button(root, "Remove");
        remove.setOnClickListener(v -> {
            video.stopPlayback();
            if (result != null) result.delete();
            showResult(false);
            status.setText("Video hata di");
        });
        showResult(false);
    }

    EditText field(LinearLayout root, String hint, String text) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(text);
        e.setSingleLine(true);
        root.addView(e);
        return e;
    }

    Button button(LinearLayout root, String text) {
        Button b = new Button(this);
        b.setText(text);
        root.addView(b);
        return b;
    }

    void showTopics() {
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, topics));
        prefs.edit().putString("topics", String.join("\n", topics)).apply();
    }

    void showResult(boolean on) {
        int v = on ? View.VISIBLE : View.GONE;
        video.setVisibility(v);
        save.setVisibility(v);
        remove.setVisibility(v);
    }

    void say(String s) { runOnUiThread(() -> status.setText(s)); }

    void start() {
        String k = key.getText().toString().trim();
        String m = model.getText().toString().trim();
        if (k.isEmpty()) { status.setText("Pehle API key daalein"); return; }
        prefs.edit().putString("key", k).putString("model", m).apply();
        String topic = topics.get(spinner.getSelectedItemPosition());
        make.setEnabled(false);
        video.stopPlayback();
        showResult(false);
        new Thread(() -> {
            try {
                say("Script likhi ja rahi hai...");
                JSONObject j = script(k, m, topic);
                JSONArray lines = j.getJSONArray("lines");
                JSONArray voice = j.getJSONArray("voice");
                say("Awaaz ban rahi hai...");
                File wav = speak(voice);
                say("Video ban rahi hai, app khuli rakhein...");
                File out = render(lines, voice, wav);
                String text = j.optString("title") + "\n" + j.optString("hashtags");
                runOnUiThread(() -> {
                    result = out;
                    showResult(true);
                    video.setVideoPath(out.getPath());
                    video.start();
                    status.setText(text);
                });
            } catch (Exception e) {
                say("Masla: " + e);
            }
            runOnUiThread(() -> make.setEnabled(true));
        }).start();
    }

    JSONObject script(String k, String m, String topic) throws Exception {
        String prompt = "YouTube Shorts ke liye '" + topic + "' par 40 second ki nayi script likho. "
                + "Pakistani Urdu. Sirf JSON: {\"title\":\"...\",\"lines\":[\"Roman Urdu line\"],"
                + "\"voice\":[\"wohi line Urdu rasm-ul-khat mein\"],\"hashtags\":\"...\"} 8 se 10 lines.";
        JSONObject body = new JSONObject()
                .put("contents", new JSONArray().put(new JSONObject()
                        .put("parts", new JSONArray().put(new JSONObject().put("text", prompt)))))
                .put("generationConfig", new JSONObject().put("responseMimeType", "application/json"));
        HttpURLConnection c = (HttpURLConnection) new URL(
                "https://generativelanguage.googleapis.com/v1beta/models/" + m + ":generateContent").openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(30000);
        c.setReadTimeout(120000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("x-goog-api-key", k);
        c.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8));
        int code = c.getResponseCode();
        InputStream in = code < 300 ? c.getInputStream() : c.getErrorStream();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) bytes.write(buf, 0, n);
        String reply = bytes.toString("UTF-8");
        if (code >= 300) throw new IOException("API " + code + " " + reply);
        JSONArray parts = new JSONObject(reply).getJSONArray("candidates")
                .getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) s.append(parts.getJSONObject(i).optString("text"));
        return new JSONObject(s.toString());
    }

    File speak(JSONArray voice) throws Exception {
        if (tts.setLanguage(new Locale("ur", "PK")) < 0)
            throw new IOException("Phone mein Urdu voice nahin. Google Text-to-speech mein Urdu download karein.");
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < voice.length(); i++) s.append(voice.getString(i)).append("\n");
        File f = new File(getCacheDir(), "voice.wav");
        f.delete();
        CountDownLatch done = new CountDownLatch(1);
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            public void onStart(String id) {}
            public void onDone(String id) { done.countDown(); }
            public void onError(String id) { done.countDown(); }
        });
        tts.synthesizeToFile(s.toString(), new Bundle(), f, "v");
        if (!done.await(120, TimeUnit.SECONDS) || f.length() < 100) throw new IOException("Awaaz nahin bani");
        return f;
    }

    File render(JSONArray lines, JSONArray voice, File wav) throws Exception {
        byte[] all = Files.readAllBytes(wav.toPath());
        ByteBuffer w = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
        int ch = 1, rate = 22050, from = 44, len = all.length - 44;
        for (int p = 12; p + 8 <= all.length; ) {
            int id = w.getInt(p), size = w.getInt(p + 4);
            if (id == 0x20746d66) { ch = w.getShort(p + 10); rate = w.getInt(p + 12); }
            if (id == 0x61746164) {
                from = p + 8;
                len = size > 0 && size <= all.length - from ? size : all.length - from;
                break;
            }
            p += 8 + size + (size & 1);
        }
        final int start = from, length = len, step = 2 * ch, hz = rate;

        MediaFormat af = MediaFormat.createAudioFormat("audio/mp4a-latm", rate, ch);
        af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        af.setInteger(MediaFormat.KEY_BIT_RATE, 96000);
        af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        int[] pos = {0};
        Track audio = encode(af, (c, i) -> {
            if (pos[0] >= length) return null;
            ByteBuffer b = c.getInputBuffer(i);
            int n = Math.min(b.capacity() / step * step, length - pos[0]);
            b.put(all, start + pos[0], n);
            long time = (long) (pos[0] / step) * 1000000L / hz;
            pos[0] += n;
            return new long[]{n, time};
        });

        MediaFormat vf = MediaFormat.createVideoFormat("video/avc", W, H);
        vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        vf.setInteger(MediaFormat.KEY_BIT_RATE, 2000000);
        vf.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
        vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        int frames = (int) ((long) (length / step) * FPS / rate) + 1;
        int total = 0;
        for (int i = 0; i < voice.length(); i++) total += voice.getString(i).length();
        int[] ends = new int[voice.length()];
        for (int i = 0, sum = 0; i < ends.length; i++) {
            sum += voice.optString(i).length();
            ends[i] = (int) ((long) frames * sum / Math.max(1, total));
        }
        byte[] y = new byte[W * H], u = new byte[W * H / 4], v = new byte[W * H / 4];
        int[] frame = {0}, line = {-1};
        Track pic = encode(vf, (c, i) -> {
            if (frame[0] >= frames) return null;
            int n = 0;
            while (n < ends.length - 1 && frame[0] >= ends[n]) n++;
            if (n != line[0]) {
                line[0] = n;
                draw(lines.optString(n), y, u, v);
            }
            Image img = c.getInputImage(i);
            Image.Plane[] p = img.getPlanes();
            for (int row = 0; row < H; row++) {
                ByteBuffer b = p[0].getBuffer();
                b.position(row * p[0].getRowStride());
                b.put(y, row * W, W);
            }
            for (int k = 1; k < 3; k++) {
                ByteBuffer b = p[k].getBuffer();
                byte[] src = k == 1 ? u : v;
                int rs = p[k].getRowStride(), ps = p[k].getPixelStride();
                for (int row = 0; row < H / 2; row++)
                    for (int col = 0; col < W / 2; col++)
                        b.put(row * rs + col * ps, src[row * W / 2 + col]);
            }
            return new long[]{W * H * 3 / 2, frame[0]++ * 1000000L / FPS};
        });

        File out = new File(getCacheDir(), "short.mp4");
        MediaMuxer mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        int vt = mux.addTrack(pic.format), at = mux.addTrack(audio.format);
        mux.start();
        for (int i = 0; i < pic.data.size(); i++) mux.writeSampleData(vt, pic.data.get(i), pic.info.get(i));
        for (int i = 0; i < audio.data.size(); i++) mux.writeSampleData(at, audio.data.get(i), audio.info.get(i));
        mux.stop();
        mux.release();
        return out;
    }

    void draw(String text, byte[] y, byte[] u, byte[] v) {
        Bitmap bm = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        c.drawColor(Color.rgb(30, 27, 75));
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setTextSize(58);
        p.setFakeBoldText(true);
        StaticLayout l = StaticLayout.Builder.obtain(text, 0, text.length(), p, W - 120)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).build();
        c.translate(60, (H - l.getHeight()) / 2f);
        l.draw(c);
        int[] px = new int[W * H];
        bm.getPixels(px, 0, W, 0, 0, W, H);
        bm.recycle();
        for (int row = 0; row < H; row++)
            for (int col = 0; col < W; col++) {
                int q = px[row * W + col];
                int r = Color.red(q), g = Color.green(q), b = Color.blue(q);
                y[row * W + col] = (byte) (((66 * r + 129 * g + 25 * b + 128) >> 8) + 16);
                if (row % 2 == 0 && col % 2 == 0) {
                    int at = row / 2 * (W / 2) + col / 2;
                    u[at] = (byte) (((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128);
                    v[at] = (byte) (((112 * r - 94 * g - 18 * b + 128) >> 8) + 128);
                }
            }
    }

    Track encode(MediaFormat f, Feed feed) throws Exception {
        MediaCodec c = MediaCodec.createEncoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        c.start();
        Track t = new Track();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean ended = false;
        while (true) {
            if (!ended) {
                int i = c.dequeueInputBuffer(10000);
                if (i >= 0) {
                    long[] r = feed.fill(c, i);
                    if (r == null) {
                        ended = true;
                        c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    } else c.queueInputBuffer(i, 0, (int) r[0], r[1], 0);
                }
            }
            int o = c.dequeueOutputBuffer(info, 10000);
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) t.format = c.getOutputFormat();
            if (o < 0) continue;
            boolean last = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                ByteBuffer src = c.getOutputBuffer(o);
                src.position(info.offset);
                src.limit(info.offset + info.size);
                ByteBuffer copy = ByteBuffer.allocate(info.size);
                copy.put(src);
                copy.flip();
                MediaCodec.BufferInfo n = new MediaCodec.BufferInfo();
                n.set(0, info.size, info.presentationTimeUs, info.flags & ~MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                t.data.add(copy);
                t.info.add(n);
            }
            c.releaseOutputBuffer(o, false);
            if (last) break;
        }
        c.stop();
        c.release();
        return t;
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req != 1 || res != RESULT_OK || data == null || result == null) return;
        try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
            Files.copy(result.toPath(), out);
            status.setText("Video save ho gayi");
        } catch (Exception e) {
            status.setText("Save nahin hui: " + e);
        }
    }
}
