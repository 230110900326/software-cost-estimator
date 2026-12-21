package com.example.estimator.analysis;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** HTTP helper that tries IPv6 and IPv4 routes instead of committing to the first DNS address. */
final class CloudflareHttpClient {
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private CloudflareHttpClient() {}

    static OkHttpClient build(long timeoutMs) {
        if (timeoutMs <= 0) throw new IllegalArgumentException("Invalid Workers AI timeout");
        return new OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .callTimeout(timeoutMs + 8_000, TimeUnit.MILLISECONDS)
                .dns(hostname -> {
                    List<InetAddress> addresses = new ArrayList<>(Arrays.asList(InetAddress.getAllByName(hostname)));
                    addresses.sort(Comparator.comparingInt(address -> address instanceof Inet4Address ? 1 : 0));
                    return addresses;
                })
                .build();
    }

    static Reply postJson(OkHttpClient client, String endpoint, String token, String payload) throws IOException {
        Request request = new Request.Builder()
                .url(endpoint)
                .header("Content-Type", "application/json")
                .header("X-AI-Service-Token", token)
                .post(RequestBody.create(payload, JSON))
                .build();
        try (Response response = client.newCall(request).execute()) {
            ResponseBody body = response.body();
            return new Reply(response.code(), body == null ? "" : body.string());
        }
    }

    record Reply(int status, String body) {}
}
