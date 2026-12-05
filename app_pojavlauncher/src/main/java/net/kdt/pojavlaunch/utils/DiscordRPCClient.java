package net.kdt.pojavlaunch.utils;

import android.content.Context;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Process;

import net.kdt.pojavlaunch.R;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Minimal Discord Rich Presence client for Android.
 *
 * <p>Discord exposes its IPC socket through local socket names
 * {@code discord-ipc-0} ... {@code discord-ipc-3}. A frame is a little-endian
 * opcode, a little-endian payload length, and a UTF-8 JSON body.</p>
 *
 * <p>Every failure is swallowed: if Discord is not installed/running, or the
 * OS blocks the socket, the game must still launch normally.</p>
 */
public final class DiscordRPCClient {

    private static final int OP_HANDSHAKE = 0;
    private static final int OP_FRAME = 1;

    private final String clientId;

    private volatile boolean running;
    private volatile Thread worker;
    private LocalSocket socket;
    private OutputStream output;

    public DiscordRPCClient(Context context) {
        String id = "";
        try {
            id = context.getString(R.string.discord_client_id);
        } catch (Throwable ignored) {
        }
        this.clientId = id;
    }

    /** Starts the IPC connection on a background thread. Safe to call repeatedly. */
    public synchronized void start() {
        if (running) return;
        running = true;
        worker = new Thread(this::run, "DiscordRPC");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * Sends an empty SET_ACTIVITY frame and closes the socket, removing the
     * presence when the game activity is destroyed.
     */
    public void clearPresence() {
        running = false;
        try {
            synchronized (this) {
                if (output != null) {
                    writeFrame(output, OP_FRAME, buildClearPayload());
                }
            }
        } catch (Throwable ignored) {
        }
        closeSocket();
        Thread thread = worker;
        worker = null;
        if (thread != null) thread.interrupt();
    }

    private void run() {
        try {
            if (!running) return;

            LocalSocket localSocket = connect();
            if (localSocket == null) return;
            if (!running) {
                try {
                    localSocket.close();
                } catch (Throwable ignored) {
                }
                return;
            }

            OutputStream out = localSocket.getOutputStream();
            synchronized (this) {
                socket = localSocket;
                output = out;
            }

            writeFrame(out, OP_HANDSHAKE, buildHandshakePayload());

            // Discord replies with a READY frame. Read it when available, but
            // do not let a missing reply stop the presence update.
            InputStream input = localSocket.getInputStream();
            try {
                localSocket.setSoTimeout(1500);
                readFrame(input);
            } catch (Throwable ignored) {
            }
            localSocket.setSoTimeout(0);

            if (!running) return;
            writeFrame(out, OP_FRAME, buildActivityPayload());

            // Keep the IPC socket open while the game is running. Discord may
            // send ping/close frames; reading also unblocks promptly when
            // clearPresence() closes the socket.
            byte[] buffer = new byte[256];
            while (running) {
                if (input.read(buffer) < 0) break;
            }
        } catch (Throwable ignored) {
        } finally {
            closeSocket();
            synchronized (this) {
                running = false;
            }
        }
    }

    private LocalSocket connect() {
        for (int i = 0; i < 4; i++) {
            String name = "discord-ipc-" + i;
            LocalSocket localSocket = tryConnect(name, LocalSocketAddress.Namespace.ABSTRACT);
            if (localSocket != null) return localSocket;
            localSocket = tryConnect(name, LocalSocketAddress.Namespace.FILESYSTEM);
            if (localSocket != null) return localSocket;
        }
        return null;
    }

    private static LocalSocket tryConnect(String name, LocalSocketAddress.Namespace namespace) {
        LocalSocket localSocket = new LocalSocket();
        try {
            localSocket.connect(new LocalSocketAddress(name, namespace));
            return localSocket;
        } catch (Throwable ignored) {
            try {
                localSocket.close();
            } catch (Throwable ignoredClose) {
            }
            return null;
        }
    }

    private void closeSocket() {
        synchronized (this) {
            try {
                if (socket != null) socket.close();
            } catch (Throwable ignored) {
            }
            socket = null;
            output = null;
        }
    }

    private String buildHandshakePayload() {
        return "{\"v\":1,\"client_id\":\"" + clientId + "\"}";
    }

    private String buildActivityPayload() {
        return "{\"cmd\":\"SET_ACTIVITY\",\"args\":{\"pid\":" + Process.myPid()
                + ",\"activity\":{\"details\":\"Playing Minecraft\","
                + "\"state\":\"On Zero Launcher\","
                + "\"assets\":{\"large_image\":\"zero_logo\",\"large_text\":\"Zero Launcher\"},"
                + "\"timestamps\":{\"start\":" + System.currentTimeMillis() + "}}}}";
    }

    private String buildClearPayload() {
        return "{\"cmd\":\"SET_ACTIVITY\",\"args\":{\"pid\":" + Process.myPid()
                + ",\"activity\":{}}}";
    }

    private static void writeFrame(OutputStream out, int opcode, String json) throws IOException {
        byte[] payload = json.getBytes(StandardCharsets.UTF_8);
        ByteBuffer frame = ByteBuffer.allocate(8 + payload.length)
                .order(ByteOrder.LITTLE_ENDIAN);
        frame.putInt(opcode);
        frame.putInt(payload.length);
        frame.put(payload);
        out.write(frame.array());
        out.flush();
    }

    private static String readFrame(InputStream in) throws IOException {
        byte[] header = new byte[8];
        readFully(in, header);
        ByteBuffer frame = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        frame.getInt(); // opcode
        int length = frame.getInt();
        if (length <= 0 || length > 1024 * 1024) return null;
        byte[] payload = new byte[length];
        readFully(in, payload);
        return new String(payload, StandardCharsets.UTF_8);
    }

    private static void readFully(InputStream in, byte[] buffer) throws IOException {
        int offset = 0;
        while (offset < buffer.length) {
            int read = in.read(buffer, offset, buffer.length - offset);
            if (read < 0) throw new IOException("Unexpected end of Discord IPC frame");
            offset += read;
        }
    }
}
