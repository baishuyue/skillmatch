package com.dgut.skillmatch.intake;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;

/** No redirect, retry, cookie, authentication or user-selected host. */
@FunctionalInterface
interface IntakeFeed {
    byte[] read(IntakeAdapter.Board board) throws IOException;

    static byte[] official(IntakeAdapter.Board board) throws IOException {
        return request(board.endpoint());
    }

    // The only non-board endpoint accepted here is an in-process loopback test fixture.
    static byte[] request(URI endpoint) throws IOException {
        boolean fixture = "http".equals(endpoint.getScheme()) && "127.0.0.1".equals(endpoint.getHost());
        boolean official = "https".equals(endpoint.getScheme()) && endpoint.getPort() == -1
                && ("boards-api.greenhouse.io".equals(endpoint.getHost()) || "api.ashbyhq.com".equals(endpoint.getHost()));
        if (!(fixture || official) || endpoint.getUserInfo() != null || endpoint.getQuery() != null) {
            throw new IOException("FEED");
        }
        var connection = (HttpURLConnection) endpoint.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(3_000);
        connection.setReadTimeout(5_000);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", "SkillMatch-Authorized-Intake/1");
        long start = System.nanoTime();
        try {
            int status = connection.getResponseCode();
            if (status != 200) throw new IOException("HTTP_" + status);
            String type = connection.getContentType();
            long expected = connection.getContentLengthLong();
            if (type == null || !"application/json".equals(type.split(";", 2)[0].strip().toLowerCase(Locale.ROOT))
                    || expected > IntakeAdapter.MAX_BYTES || connection.getHeaderField("Content-Range") != null
                    || connection.getHeaderField("Link") != null) {
                throw new IOException("BODY");
            }
            try (var in = connection.getInputStream(); var output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (System.nanoTime() - start > Duration.ofSeconds(15).toNanos()
                            || output.size() + count > IntakeAdapter.MAX_BYTES) throw new IOException("LIMIT");
                    output.write(buffer, 0, count);
                }
                if (expected >= 0 && expected != output.size()) throw new IOException("INCOMPLETE");
                return output.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }
}
