package com.murga.channelstudio;

import android.os.Bundle;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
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
        HttpURLConnection c = open("https://pixabay.com/api/videos/?per_page=5&safesearch=true&key="
                + URLEncoder.encode(k, "UTF-8") + "&q=" + URLEncoder.encode(query, "UTF-8"));
        if (c.getResponseCode() != 200) throw new IOException("Pixabay error " + c.getResponseCode());
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        InputStream in = c.getInputStream();
        byte[] buf = new byte[8192];
        for (int r; (r = in.read(buf)) > 0; ) bytes.write(buf, 0, r);
        JSONArray hits = new JSONObject(bytes.toString("UTF-8")).getJSONArray("hits");
        if (hits.length() == 0) return null;
        JSONObject videos = hits.getJSONObject(new Random().nextInt(hits.length())).getJSONObject("videos");
        String link = videos.getJSONObject("medium").optString("url");
        if (link.isEmpty()) link = videos.getJSONObject("small").optString("url");
        if (link.isEmpty()) return null;
        File out = new File(getCacheDir(), "clip" + n + ".mp4");
        Files.copy(open(link).getInputStream(), out.toPath(), StandardCopyOption.REPLACE_EXISTING);
        return out;
    }
}
