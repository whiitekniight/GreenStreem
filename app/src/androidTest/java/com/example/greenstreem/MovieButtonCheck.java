package com.example.greenstreem;

import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.view.inspector.WindowInspector;
import java.util.concurrent.atomic.AtomicReference;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Use Android APIs alone so this also works against a fully optimized, obfuscated player. */
public final class MovieButtonCheck extends Instrumentation {
    private boolean saveSample;
    private final CountDownLatch first = new CountDownLatch(1);
    private final CountDownLatch gate = new CountDownLatch(1);
    private final AtomicInteger requests = new AtomicInteger();

    @Override public void onCreate(Bundle arguments) {
        saveSample = arguments != null && "true".equals(arguments.getString("saveSample"));
        super.onCreate(arguments);
        start();
    }

    private TextView locate(View v, String text) {
        if (!v.isShown()) return null;
        if (v instanceof TextView && ((TextView) v).getText().toString().startsWith(text)) return (TextView) v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i=0; i<group.getChildCount(); i++) {
                TextView found = locate(group.getChildAt(i),text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private TextView find(String text) throws InterruptedException {
        AtomicReference<TextView> result = new AtomicReference<>();
        for (int i=0; i<80; i++) {
            runOnMainSync(() -> {
                for (View v: WindowInspector.getGlobalWindowViews()) {
                    TextView found = locate(v,text);
                    if (found != null) {
                        result.set(found);
                        break;
                    }
                }
            });
            if (result.get() != null) return result.get();
            Thread.sleep(120);
        }
        throw new AssertionError("Missing " + text);
    }

    private void note(String s) {
        android.util.Log.i("MovieButtonCheck",s);
        Bundle status = new Bundle();
        status.putString("stream", s + "\n");
        sendStatus(1, status);
    }

    private Intent launch(String name) {
        return new Intent().setClassName(getTargetContext(), "com.example.greenstreem." + name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private void serve(ServerSocket server) {
        while (!server.isClosed()) {
            try (Socket socket = server.accept()) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream()));
                String line = reader.readLine();
                if (line == null || !line.startsWith("GET ")) continue;
                while ((line = reader.readLine()) != null && !line.isEmpty()) {}
                requests.incrementAndGet();
                first.countDown();
                gate.await(20, TimeUnit.SECONDS);
                if (saveSample) {
                    byte[] bytes = new byte[1048699];
                    for (int i=0;i<bytes.length;i++) bytes[i] = (byte)(i * 7);
                    socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: " +
                        bytes.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    socket.getOutputStream().write(bytes);
                    continue;
                }
                socket.getOutputStream().write(("HTTP/1.1 503 Busy\r\nRetry-After: 0\r\n" +
                    "Content-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            } catch (Exception e) { return; }
        }
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        int code = 0;
        try (ServerSocket server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))) {
            Thread worker = new Thread(() -> serve(server));
            worker.setDaemon(true);
            worker.start();
            String title = "GreenStreem-Test-" + UUID.randomUUID();
            if (saveSample) note(title + ".mp4");
            android.app.Activity movie = startActivitySync(launch("MainActivity")
                .putExtra("show_movie_details", true).putExtra("movie_stream_id", 2147483646)
                .putExtra("movie_name", title)
                .putExtra("movie_direct_url", "http://127.0.0.1:" + server.getLocalPort() + "/offline.mp4")
                .putExtra("movie_container_extension", "mp4"));
            TextView button = find("Download");
            if (!"Download".contentEquals(button.getText())) throw new AssertionError("Wrong action");
            runOnMainSync(() -> { for (int i=0; i<4; i++) button.performClick(); });
            if (!first.await(15,TimeUnit.SECONDS)) throw new AssertionError("No GET");
            note("Four presses delivered, first GET received");
            int id = movie.getResources().getIdentifier("navSettings","id",movie.getPackageName());
            if (id == 0) throw new AssertionError("Settings button missing");
            runOnMainSync(() -> movie.findViewById(id).performClick());
            TextView downloads = find("Downloads");
            runOnMainSync(() -> {
                View row = downloads;
                while (!row.isClickable() && row.getParent() instanceof View) row = (View)row.getParent();
                row.performClick();
            });
            find("Stop download");
            note("Progress and stop control visible");
            gate.countDown();
            find(saveSample ? "Movie saved" : "Couldn’t get the movie");
            if (requests.get() != 1) throw new AssertionError("GET count " + requests.get());
            result.putString("stream","PASS Download button, 4 presses, 1 GET, " + (saveSample ? "saved" : "failed transfer visible"));
            code = -1;
        } catch (Throwable e) {
            result.putString("stream","FAIL " + (e instanceof AssertionError ? e.getMessage() : e.getClass().getSimpleName()));
        } finally {
            gate.countDown();
        }
        android.util.Log.i("MovieButtonCheck", result.getString("stream"));
        finish(code,result);
    }
}
