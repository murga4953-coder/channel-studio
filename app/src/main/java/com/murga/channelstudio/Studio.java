package com.murga.channelstudio;

import android.graphics.*;
import android.media.*;
import android.os.Bundle;
import android.text.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

public class Studio extends MainActivity {
    static final int RATE = 12;
    EditText pexels;
    JSONArray search;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        pexels = new EditText(this);
        pexels.setHint("Pexels API key");
        pexels.setSingleLine(true);
        pexels.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pexels.setText(prefs.getString("pexels", ""));
        ((LinearLayout) key.getParent()).addView(pexels, 1);
    }

    @Override
    JSONObject script(String k, String m, String topic) throws Exception {
        JSONObject j = super.script(k, m, topic + "' (JSON mein 'search' array bhi do: har line ke liye "
                + "2-3 English words stock video dhoondne ko, drone, aerial, close up, wide shot mila kar) '");
        search = j.optJSONArray("search");
        return j;
    }

    HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(30000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", "ChannelStudio");
        return c;
    }

    File clip(String query, int n) throws Exception {
        String k = pexels.getText().toString().trim();
        if (k.isEmpty()) throw new IOException("Pexels API key daalein");
        prefs.edit().putString("pexels", k).apply();
        HttpURLConnection c = open("https://api.pexels.com/videos/search?orientation=portrait&per_page=5&query="
                + URLEncoder.encode(query, "UTF-8"));
        c.setRequestProperty("Authorization", k);
        if (c.getResponseCode() != 200) throw new IOException("Pexels error " + c.getResponseCode());
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        InputStream in = c.getInputStream();
        byte[] buf = new byte[8192];
        for (int r; (r = in.read(buf)) > 0; ) bytes.write(buf, 0, r);
        JSONArray videos = new JSONObject(bytes.toString("UTF-8")).getJSONArray("videos");
        if (videos.length() == 0) return null;
        JSONArray files = videos.getJSONObject(new Random().nextInt(videos.length())).getJSONArray("video_files");
        String link = null;
        int best = Integer.MAX_VALUE;
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.getJSONObject(i);
            int score = Math.abs(f.optInt("height") - 1280);
            if (f.optString("file_type").equals("video/mp4") && score < best) {
                best = score;
                link = f.getString("link");
            }
        }
        if (link == null) return null;
        File out = new File(getCacheDir(), "clip" + n + ".mp4");
        Files.copy(open(link).getInputStream(), out.toPath(), StandardCopyOption.REPLACE_EXISTING);
        return out;
    }

    @Override
    File render(JSONArray lines, JSONArray voice, File wav) throws Exception {
        MediaMetadataRetriever[] shots = new MediaMetadataRetriever[voice.length()];
        long[] dur = new long[shots.length];
        for (int i = 0; i < shots.length; i++) {
            say("Shot " + (i + 1) + "/" + shots.length + " download ho raha hai...");
            File f = clip(search == null ? "aerial drone" : search.optString(i, "aerial drone"), i);
            if (f == null) f = clip("aerial drone landscape", i);
            if (f == null) throw new IOException("Koi clip nahin mili");
            shots[i] = new MediaMetadataRetriever();
            shots[i].setDataSource(f.getPath());
            dur[i] = Long.parseLong(shots[i].extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)) * 1000;
        }

        byte[] all = Files.readAllBytes(wav.toPath());
        ByteBuffer w = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
        int ch = w.getShort(22), hz = w.getInt(24), step = 2 * ch;
        int length = (all.length - 44) / step * step;
        MediaFormat af = MediaFormat.createAudioFormat("audio/mp4a-latm", hz, ch);
        af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        af.setInteger(MediaFormat.KEY_BIT_RATE, 96000);
        af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        int[] pos = {0};
        Track audio = encode(af, (c, i) -> {
            if (pos[0] >= length) return null;
            ByteBuffer b = c.getInputBuffer(i);
            int n = Math.min(b.capacity() / step * step, length - pos[0]);
            b.put(all, 44 + pos[0], n);
            long time = (long) (pos[0] / step) * 1000000L / hz;
            pos[0] += n;
            return new long[]{n, time};
        });

        int frames = (int) ((long) (length / step) * RATE / hz) + 1;
        int total = 0;
        for (int i = 0; i < voice.length(); i++) total += voice.getString(i).length();
        int[] ends = new int[voice.length()];
        for (int i = 0, sum = 0; i < ends.length; i++) {
            sum += voice.getString(i).length();
            ends[i] = (int) ((long) frames * sum / Math.max(1, total));
        }

        MediaFormat vf = MediaFormat.createVideoFormat("video/avc", W, H);
        vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        vf.setInteger(MediaFormat.KEY_BIT_RATE, 4000000);
        vf.setInteger(MediaFormat.KEY_FRAME_RATE, RATE);
        vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        Bitmap screen = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(screen);
        TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(Color.WHITE);
        text.setTextSize(48);
        text.setFakeBoldText(true);
        Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
        Paint shade = new Paint();
        shade.setColor(0x99000000);
        int[] px = new int[W * H];
        int[] frame = {0}, shot = {0}, first = {0};
        Track pic = encode(vf, (c, i) -> {
            if (frame[0] >= frames) return null;
            while (shot[0] < ends.length - 1 && frame[0] >= ends[shot[0]]) {
                shot[0]++;
                first[0] = frame[0];
                say("Video ban rahi hai: " + (100 * frame[0] / frames) + "%");
            }
            int s = shot[0];
            long t = (frame[0] - first[0]) * 1000000L / RATE;
            Bitmap pictureFrame = shots[s].getFrameAtTime(t % Math.max(1, dur[s]), MediaMetadataRetriever.OPTION_CLOSEST);
            if (pictureFrame != null) {
                float zoom = 1 + 0.08f * Math.min(1f, t / 5000000f);
                float scale = Math.max((float) W / pictureFrame.getWidth(), (float) H / pictureFrame.getHeight()) * zoom;
                float dw = pictureFrame.getWidth() * scale, dh = pictureFrame.getHeight() * scale;
                canvas.drawBitmap(pictureFrame, null, new RectF((W - dw) / 2, (H - dh) / 2, (W + dw) / 2, (H + dh) / 2), smooth);
                pictureFrame.recycle();
            }
            String line = lines.optString(s);
            StaticLayout l = StaticLayout.Builder.obtain(line, 0, line.length(), text, W - 100)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).build();
            canvas.save();
            canvas.translate(50, H - 260 - l.getHeight());
            canvas.drawRect(-20, -20, W - 80, l.getHeight() + 20, shade);
            l.draw(canvas);
            canvas.restore();
            screen.getPixels(px, 0, W, 0, 0, W, H);

            Image img = c.getInputImage(i);
            Image.Plane[] p = img.getPlanes();
            ByteBuffer yb = p[0].getBuffer(), ub = p[1].getBuffer(), vb = p[2].getBuffer();
            byte[] yr = new byte[W];
            for (int row = 0; row < H; row++) {
                for (int col = 0; col < W; col++) {
                    int q = px[row * W + col];
                    int r = (q >> 16) & 255, g = (q >> 8) & 255, b = q & 255;
                    yr[col] = (byte) (((66 * r + 129 * g + 25 * b + 128) >> 8) + 16);
                    if (row % 2 == 0 && col % 2 == 0) {
                        ub.put(row / 2 * p[1].getRowStride() + col / 2 * p[1].getPixelStride(),
                                (byte) (((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128));
                        vb.put(row / 2 * p[2].getRowStride() + col / 2 * p[2].getPixelStride(),
                                (byte) (((112 * r - 94 * g - 18 * b + 128) >> 8) + 128));
                    }
                }
                yb.position(row * p[0].getRowStride());
                yb.put(yr);
            }
            return new long[]{W * H * 3 / 2, frame[0]++ * 1000000L / RATE};
        });
        for (MediaMetadataRetriever r : shots) r.release();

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
}
