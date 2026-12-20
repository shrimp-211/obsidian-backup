package com.obsidian.backup.common;

import java.io.*;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** One worker owns the stream. Rust processes one newline-delimited request at a time. */
public final class IpcClient implements AutoCloseable {
    private final String socketPath;
    private final String authToken;
    private final Logger logger;
    private final long connectTimeoutMs;
    private final long requestTimeoutMs;
    private final ConcurrentLinkedQueue<Runnable> callbacks = new ConcurrentLinkedQueue<>();
    private volatile Session session;

    public interface Logger {
        void info(String msg, Object... args);
        void warn(String msg, Object... args);
        void error(String msg, Object... args);
    }

    public IpcClient(String socketPath, String authToken, Logger logger) {
        this(socketPath, authToken, logger, 5000, 1800000);
    }

    public IpcClient(String socketPath, String authToken, Logger logger, long connectTimeoutMs, long requestTimeoutMs) {
        this.socketPath = socketPath;
        this.authToken = authToken != null ? authToken : "obsidian-default-token";
        this.logger = logger;
        this.connectTimeoutMs = connectTimeoutMs;
        this.requestTimeoutMs = requestTimeoutMs;
    }

    /** Game loaders call this without waiting on an IPC handshake on the tick thread. */
    public synchronized void connectAsync() {
        if (session != null && session.worker.isAlive()) return;
        var next = new Session();
        session = next;
        next.authenticated.orTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS).whenComplete((ok, error) -> {
            if (error != null) {
                logger.warn("[IPC] Connection failed: {}", error.toString());
                next.stop();
            } else {
                logger.info("[IPC] Connected at {}", socketPath);
            }
        });
        next.worker.setDaemon(true);
        next.worker.start();
    }

    public synchronized boolean connect() {
        connectAsync();
        try {
            session.authenticated.get();
            return isConnected();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            // The handshake failure has already been logged.
        }
        close();
        return false;
    }

    @Override
    public synchronized void close() {
        var current = session;
        session = null;
        if (current != null) current.stop();
    }

    public boolean isConnected() {
        var current = session;
        return current != null && current.ready;
    }

    /** Run game callbacks only on the server tick thread. */
    public void pollResponses() {
        var current = session;
        if (current != null && !current.worker.isAlive() && System.nanoTime() - current.retryAfter >= 0) {
            synchronized (this) {
                if (session == current) connectAsync();
            }
        }
        Runnable callback;
        while ((callback = callbacks.poll()) != null) {
            try {
                callback.run();
            } catch (RuntimeException e) {
                logger.error("[IPC] Callback failed: {}", e.toString());
            }
        }
    }

    public boolean sendRequest(IpcProtocol.OpCode op, Map<String, Object> params,
                               Consumer<IpcProtocol.Response> callback) {
        var call = new Call(op, params);
        call.result.thenAccept(response -> callbacks.add(() -> callback.accept(response)));
        return submit(call);
    }

    /** Blocking API for callers outside the game thread. Never read from the socket here. */
    public IpcProtocol.Response sendRequestSync(IpcProtocol.OpCode op, Map<String, Object> params) {
        var call = new Call(op, params);
        if (!submit(call)) return null;
        try {
            return call.result.get(requestTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            logger.warn("[IPC] Request failed: {}", e.toString());
        }
        call.result.cancel(false);
        return null;
    }

    private boolean submit(Call call) {
        var current = session;
        if (current != null && current.enqueue(call)) return true;
        call.fail("Sidecar disconnected or busy");
        return false;
    }

    private static final class Call {
        final IpcProtocol.Request request;
        final CompletableFuture<IpcProtocol.Response> result = new CompletableFuture<>();

        Call(IpcProtocol.OpCode op, Map<String, Object> params) {
            request = new IpcProtocol.Request(op.code, params);
        }

        void fail(String message) {
            result.complete(error(message));
        }

        IpcProtocol.Response error(String message) {
            var response = new IpcProtocol.Response();
            response.tx_id = request.tx_id;
            response.status = "error";
            response.message = message;
            return response;
        }
    }

    private final class Session {
        final Thread worker = new Thread(this::run, "Obsidian-IPC");
        final CompletableFuture<Void> authenticated = new CompletableFuture<>();
        final BlockingQueue<Call> pending = new ArrayBlockingQueue<>(64);
        volatile boolean ready;
        volatile long retryAfter;
        private volatile AutoCloseable transport;

        synchronized boolean enqueue(Call call) {
            return ready && pending.offer(call);
        }

        synchronized void stop() {
            ready = false;
            retryAfter = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            worker.interrupt();
            if (transport != null) {
                try { transport.close(); } catch (Exception ignored) {}
                transport = null;
            }
            Call call;
            while ((call = pending.poll()) != null) call.fail("Sidecar disconnected");
        }

        void run() {
            Call current = null;
            try {
                InputStream in;
                OutputStream out;
                if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
                    var pipe = NamedPipe.open(socketPath);
                    transport = pipe;
                    in = pipe.input;
                    out = pipe.output;
                } else {
                    var channel = SocketChannel.open(UnixDomainSocketAddress.of(socketPath));
                    transport = channel;
                    in = Channels.newInputStream(channel);
                    out = Channels.newOutputStream(channel);
                }
                if (worker.isInterrupted()) return;
                var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                var auth = new IpcProtocol.Request("auth", IpcProtocol.paramsAuth(authToken));
                var reply = exchange(auth, reader, out);
                if (!"ok".equals(reply.status)) throw new IOException("Sidecar rejected authentication");
                ready = true;
                if (!authenticated.complete(null)) return;

                while (ready) {
                    current = pending.take();
                    if (!current.result.isCancelled()) {
                        // A timed-out command might have completed on the daemon. Do not replay it.
                        var timeout = current.error("Sidecar response timed out. Check daemon logs before retrying.");
                        current.result.completeOnTimeout(timeout, requestTimeoutMs, TimeUnit.MILLISECONDS)
                            .whenComplete((replyValue, error) -> {
                                if (replyValue == timeout || error != null) stop();
                            });
                        current.result.complete(exchange(current.request, reader, out));
                    }
                    current = null;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                if (ready) logger.warn("[IPC] Connection lost: {}", e.toString());
                authenticated.completeExceptionally(e);
            } finally {
                if (current != null) current.fail("Sidecar disconnected during request");
                stop();
            }
        }

        private IpcProtocol.Response exchange(IpcProtocol.Request request, BufferedReader reader,
                                               OutputStream out) throws IOException {
            out.write((IpcProtocol.toJson(request) + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            String line = reader.readLine();
            if (line == null) throw new EOFException("No Sidecar response");
            var reply = IpcProtocol.parseResponse(line);
            // Rust sends a null tx_id only for the initial authentication response.
            if (reply == null || reply.status == null ||
                (!request.tx_id.equals(reply.tx_id) && !(request.op.equals("auth") && reply.tx_id == null))) {
                throw new IOException("Invalid Sidecar response or transaction ID");
            }
            return reply;
        }
    }
}
