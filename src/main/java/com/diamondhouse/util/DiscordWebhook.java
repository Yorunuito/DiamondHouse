package com.diamondhouse.util;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Native, zero-dependency Discord Webhook dispatcher using Java 21 HttpClient.
 * Sends are funnelled through a single bounded queue drained at a human-safe
 * rate so bursts (mass listings) never hit Discord's 5-requests/2s bucket.
 * ponytail: Native HttpClient avoids adding external Discord libraries.
 */
public final class DiscordWebhook {

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    /** Max posts kept while the worker is busy; oldest overflow is dropped. */
    private static final int MAX_QUEUED = 64;
    /** Minimum gap between two webhook posts (ms) — keeps us under 5/2s. */
    private static final long MIN_INTERVAL_MS = 400L;

    private static final LinkedBlockingQueue<Payload> QUEUE = new LinkedBlockingQueue<>(MAX_QUEUED);
    private static final AtomicBoolean WORKER_STARTED = new AtomicBoolean(false);

    /** One queued post: the webhook may change on /dh reload, so pair it with the body. */
    private record Payload(String url, String json) {}

    private DiscordWebhook() {}

    public static void sendEmbed(String webhookUrl, String title, String description, int colorHex) {
        if (webhookUrl == null || webhookUrl.trim().isEmpty() || !webhookUrl.startsWith("http")) {
            return;
        }

        String json = "{\"embeds\":[{" +
                "\"title\":\"" + escapeJson(title) + "\"," +
                "\"description\":\"" + escapeJson(description) + "\"," +
                "\"color\":" + colorHex +
                "}]}";

        try {
            // Bounded queue: when full, drop the oldest entry instead of growing forever.
            while (!QUEUE.offer(new Payload(webhookUrl, json))) {
                QUEUE.poll();
            }
            ensureWorker();
        } catch (Exception ignored) {
            // Failed webhook send should never crash or interrupt gameplay
        }
    }

    private static void ensureWorker() {
        if (!WORKER_STARTED.compareAndSet(false, true)) return;
        Thread worker = new Thread(DiscordWebhook::drainQueue, "DiamondHouse-Discord");
        worker.setDaemon(true);
        worker.start();
    }

    private static void drainQueue() {
        while (true) {
            try {
                Payload payload = QUEUE.take();
                post(payload.url(), payload.json());
                Thread.sleep(MIN_INTERVAL_MS);
            } catch (InterruptedException e) {
                WORKER_STARTED.set(false);
                Thread.currentThread().interrupt();
                return;
            } catch (Throwable ignored) {
                // Never let a network failure kill the worker
            }
        }
    }

    private static void post(String webhookUrl, String json) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(webhookUrl))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "DiamondHouse-Minecraft-Plugin")
                    .timeout(Duration.ofSeconds(5))
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();

            CLIENT.send(request, HttpResponse.BodyHandlers.discarding());
        } catch (Exception ignored) {
            // Failed webhook send should never crash or interrupt gameplay
        }
    }

    private static String escapeJson(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(raw.length() + 16);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    // Any other control character would produce invalid JSON
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
