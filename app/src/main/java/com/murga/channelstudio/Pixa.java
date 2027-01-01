package com.murga.channelstudio;

import android.os.Bundle;
import org.json.*;
import java.io.*;
import java.net.*;
import java.util.*;

public class Pixa extends Studio {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        pexels.setHint("Pixabay API key");
    }

    @Override
    File clip(String query, int n) throws Exception {
        String k = pexels.getText().toString().trim();
        if (k.isEmpty()) throw new IOException("Pixabay API key daalein");
        prefs.edit().putString("pexels", k).apply();
        if (query.length() > 100) query = query.substring(0, 100);
        IOException last = null;
        for (int t = 1; t <= 3; t++) {
            try {
                return fetch(k, query, n);
            } catch (IOException e) {
                last = e;
                say("Shot " + (n + 1) + ": dobara koshish " + t + "/3");
                Thread.sleep(3000);
            }
        }
        throw last;
    }

    File fetch(String k, String query, int n) throws Exception {
        HttpURLConnection c = open("https://pixabay.com/api/videos/?per_page=5&safesearch=true&key="
                + URLEncoder.encode(k, "UTF-8") + "&q=" + URLEncoder.encode(query, "UTF-8"));
        if (c.getResponseCode() != 200) throw new IOException("Pixabay error " + c.getResponseCode());
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        copy(c.getInputStream(), bytes, null);
        JSONArray hits = new JSONObject(bytes.toString("UTF-8")).getJSONArray("hits");
        if (hits.length() == 0) return null;
        JSONObject videos = hits.getJSONObject(new Random().nextInt(hits.length())).getJSONObject("videos");
        String link = videos.getJSONObject("tiny").optString("url");
        if (link.isEmpty()) link = videos.getJSONObject("small").optString("url");
        if (link.isEmpty()) return null;
        File out = new File(getCacheDir(), "clip" + n + ".mp4");
        HttpURLConnection d = open(link);
        d.setReadTimeout(20000);
        try (OutputStream o = new FileOutputStream(out)) {
            copy(d.getInputStream(), o, "Shot " + (n + 1) + " download: ");
        }
        return out;
    }

    void copy(InputStream in, OutputStream out, String label) throws IOException {
        byte[] buf = new byte[16384];
        long total = 0, shown = 0;
        for (int r; (r = in.read(buf)) > 0; ) {
            out.write(buf, 0, r);
            total += r;
            if (label != null && total - shown > 100000) {
                shown = total;
                say(label + (total / 1024) + " KB");
            }
        }
    }
}
