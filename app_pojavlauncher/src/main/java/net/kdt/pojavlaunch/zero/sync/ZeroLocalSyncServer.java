package net.kdt.pojavlaunch.zero.sync;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroOperationLog;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ephemeral local-network Zero Sync transfer server. Runs only while actively
 * pairing or serving an authorized local transfer session, authenticates peers
 * with AES-GCM + trusted pairing secrets, and exposes zero files outside explicit
 * category source roots.
 */
public final class ZeroLocalSyncServer implements Closeable {

    private static final String COMP = "zero.sync.server";
    private static final int MAX_FRAME_BYTES = 2 * 1024 * 1024;
    private static final int SOCKET_TIMEOUT_MS = 15_000;
    private static final Gson GSON = new GsonBuilder().create();

    @Keep
    public static final class WireRequest {
        public String op; // PAIR_HELLO, GET_MANIFEST, GET_FILE_CHUNK
        public String clientDeviceId;
        public String clientNickname;
        public String pairingCode;
        public List<SyncContracts.SyncCategory> categories;
        public String relativePath;
        public long offset;
        public int chunkSize;
    }

    @Keep
    public static final class WireResponse {
        public boolean ok;
        public String errorCode;
        public String errorMessage;
        public String serverDeviceId;
        public String serverNickname;
        public SyncContracts.SyncManifest manifest;
        public byte[] chunkBytes;
        public long totalFileSize;
        public boolean eof;
    }

    private final ZeroSyncPairingService mPairingService;
    private final List<ZeroSyncManifestBuilder.CategorySourceRoot> mSourceRoots;
    private final ExecutorService mExecutor = Executors.newCachedThreadPool();

    private volatile ServerSocket mServerSocket;
    private volatile boolean mRunning;
    @Nullable private volatile ZeroSyncPairingService.PairingOffer mActiveOffer;
    // One bundle per peer: two devices syncing at once used to overwrite each
    // other's manifest between GET_MANIFEST and GET_FILE_CHUNK.
    private final java.util.concurrent.ConcurrentHashMap<String, ZeroSyncManifestBuilder.BuiltManifestBundle> mBundlesByPeer =
            new java.util.concurrent.ConcurrentHashMap<>();

    public ZeroLocalSyncServer(@NonNull ZeroSyncPairingService pairingService,
                               @NonNull List<ZeroSyncManifestBuilder.CategorySourceRoot> sourceRoots) {
        this.mPairingService = pairingService;
        this.mSourceRoots = sourceRoots;
    }

    @NonNull
    public ZeroResult<Integer> start(@Nullable InetAddress bindAddress, int port) {
        if (mRunning && mServerSocket != null) {
            return ZeroResult.ok(mServerSocket.getLocalPort());
        }
        try {
            mServerSocket = new ServerSocket(port, 8, bindAddress);
            mRunning = true;
            mExecutor.execute(this::acceptLoop);
            int boundPort = mServerSocket.getLocalPort();
            ZeroOperationLog.global().info(COMP, "start", "Zero Sync local server listening on port " + boundPort);
            return ZeroResult.ok(boundPort);
        } catch (IOException e) {
            return ZeroResult.fail(ZeroError.fromException(
                    ZeroError.Code.IO_ERROR, COMP, "Failed starting local sync server", e));
        }
    }

    public void setActivePairingOffer(@Nullable ZeroSyncPairingService.PairingOffer offer) {
        this.mActiveOffer = offer;
    }

    public int getPort() {
        return mServerSocket != null ? mServerSocket.getLocalPort() : -1;
    }

    @Override
    public void close() {
        mRunning = false;
        mActiveOffer = null;
        ServerSocket ss = mServerSocket;
        mServerSocket = null;
        if (ss != null) {
            try { ss.close(); } catch (IOException ignored) {}
        }
        mExecutor.shutdownNow();
    }

    private void acceptLoop() {
        while (mRunning) {
            ServerSocket ss = mServerSocket;
            if (ss == null || ss.isClosed()) break;
            try {
                Socket client = ss.accept();
                client.setSoTimeout(SOCKET_TIMEOUT_MS);
                mExecutor.execute(() -> handleClient(client));
            } catch (IOException ignored) {
                if (!mRunning) break;
            }
        }
    }

    private void handleClient(@NonNull Socket socket) {
        try (Socket s = socket;
             DataInputStream in = new DataInputStream(s.getInputStream());
             DataOutputStream out = new DataOutputStream(s.getOutputStream())) {

            String claimedPeerId = readUtfBounded(in, 128);
            byte[] encryptedFrame = readBytesBounded(in, MAX_FRAME_BYTES);

            // Check pairing mode first if offer is active and peer matches offer or initiates PAIR_HELLO
            byte[] peerKey = mPairingService.getSharedKeyForTrustedPeer(claimedPeerId);
            boolean usedOfferKey = false;
            if (peerKey == null && mActiveOffer != null && System.currentTimeMillis() <= mActiveOffer.expiresAtEpochMs) {
                peerKey = net.kdt.pojavlaunch.zero.core.ZeroBase64.decode(mActiveOffer.base64SharedKey);
                usedOfferKey = true;
            }

            if (peerKey == null) {
                WireResponse err = errorResponse(ZeroError.Code.UNAUTHORIZED_PEER.name(), "Peer is not paired or trust was revoked");
                byte[] rawErr = GSON.toJson(err).getBytes(StandardCharsets.UTF_8);
                writeBytes(out, rawErr);
                return;
            }

            WireRequest req;
            try {
                byte[] plain = mPairingService.decryptAesGcm(peerKey, encryptedFrame);
                req = GSON.fromJson(new String(plain, StandardCharsets.UTF_8), WireRequest.class);
            } catch (GeneralSecurityException gse) {
                WireResponse err = errorResponse(ZeroError.Code.UNAUTHORIZED_PEER.name(), "Authentication tag invalid");
                writeBytes(out, GSON.toJson(err).getBytes(StandardCharsets.UTF_8));
                return;
            }

            WireResponse resp = dispatch(req, claimedPeerId, usedOfferKey, null);
            byte[] plainResp = GSON.toJson(resp).getBytes(StandardCharsets.UTF_8);
            byte[] encResp = mPairingService.encryptAesGcm(peerKey, plainResp);
            writeBytes(out, encResp);
        } catch (Throwable ignored) {
        }
    }

    @NonNull
    private WireResponse dispatch(@Nullable WireRequest req,
                                  @NonNull String claimedPeerId,
                                  boolean usedOfferKey,
                                  @Nullable String remoteEndpoint) {
        if (req == null || req.op == null) {
            return errorResponse(ZeroError.Code.MALFORMED_DATA.name(), "Missing operation");
        }
        ZeroSyncPairingService.LocalIdentity self = mPairingService.getOrCreateLocalIdentity(null);

        if ("PAIR_HELLO".equals(req.op)) {
            ZeroSyncPairingService.PairingOffer offer = mActiveOffer;
            if (offer == null || System.currentTimeMillis() > offer.expiresAtEpochMs) {
                return errorResponse(ZeroError.Code.UNAUTHORIZED_PEER.name(), "No active pairing window");
            }
            if (offer.pairingCode != null && !offer.pairingCode.equals(req.pairingCode)) {
                return errorResponse(ZeroError.Code.UNAUTHORIZED_PEER.name(), "Pairing verification code mismatch");
            }
            String peerName = (req.clientNickname == null || req.clientNickname.trim().isEmpty())
                    ? claimedPeerId : req.clientNickname.trim();
            mPairingService.acceptRemoteOffererPeer(claimedPeerId, peerName, remoteEndpoint, offer);
            WireResponse ok = new WireResponse();
            ok.ok = true;
            ok.serverDeviceId = self.deviceId;
            ok.serverNickname = self.nickname;
            return ok;
        }

        if (usedOfferKey || mPairingService.getTrustedDevice(claimedPeerId) == null) {
            return errorResponse(ZeroError.Code.UNAUTHORIZED_PEER.name(), "Device is not paired");
        }

        if ("GET_MANIFEST".equals(req.op)) {
            Set<SyncContracts.SyncCategory> cats = EnumSet.noneOf(SyncContracts.SyncCategory.class);
            if (req.categories != null) cats.addAll(req.categories);
            ZeroResult<ZeroSyncManifestBuilder.BuiltManifestBundle> built =
                    ZeroSyncManifestBuilder.build(self.deviceId, mSourceRoots, cats);
            if (built.isFailure()) {
                return errorResponse(built.getError().code.name(), built.getError().message);
            }
            mBundlesByPeer.put(claimedPeerId, built.requireValue());
            WireResponse ok = new WireResponse();
            ok.ok = true;
            ok.serverDeviceId = self.deviceId;
            ok.serverNickname = self.nickname;
            ok.manifest = built.requireValue().manifest;
            return ok;
        }

        if ("GET_FILE_CHUNK".equals(req.op)) {
            ZeroSyncManifestBuilder.BuiltManifestBundle bundle = mBundlesByPeer.get(claimedPeerId);
            if (bundle == null || req.relativePath == null) {
                return errorResponse(ZeroError.Code.NOT_FOUND.name(), "Manifest must be fetched first");
            }
            if (!ZeroArchiveSafety.isSafeRelativePath(req.relativePath)
                    || ZeroArchiveSafety.isForbiddenCredentialPath(req.relativePath)) {
                return errorResponse(ZeroError.Code.PATH_TRAVERSAL.name(), "Unsafe file path");
            }
            File srcFile = bundle.relativePathToSourceFile.get(req.relativePath);
            if (srcFile == null || !srcFile.isFile()) {
                return errorResponse(ZeroError.Code.NOT_FOUND.name(), "File not in manifest: " + req.relativePath);
            }
            int chunkCap = req.chunkSize > 0 ? Math.min(req.chunkSize, 512 * 1024) : 256 * 1024;
            long offset = Math.max(0L, req.offset);
            try (RandomAccessFile raf = new RandomAccessFile(srcFile, "r")) {
                long len = raf.length();
                if (offset > len) offset = len;
                raf.seek(offset);
                int toRead = (int) Math.min(chunkCap, len - offset);
                byte[] buf = new byte[toRead];
                int actual = toRead > 0 ? raf.read(buf) : 0;
                if (actual < 0) actual = 0;

                WireResponse ok = new WireResponse();
                ok.ok = true;
                ok.totalFileSize = len;
                ok.chunkBytes = actual == buf.length ? buf : Arrays.copyOf(buf, actual);
                ok.eof = (offset + actual) >= len;
                return ok;
            } catch (IOException e) {
                return errorResponse(ZeroError.Code.IO_ERROR.name(), "Read error: " + e.getMessage());
            }
        }

        return errorResponse(ZeroError.Code.UNSUPPORTED_OPERATION.name(), "Unknown op: " + req.op);
    }

    @NonNull
    private static WireResponse errorResponse(@NonNull String code, @NonNull String msg) {
        WireResponse r = new WireResponse();
        r.ok = false;
        r.errorCode = code;
        r.errorMessage = msg;
        return r;
    }

    @NonNull
    private static String readUtfBounded(@NonNull DataInputStream in, int maxLen) throws IOException {
        int len = in.readInt();
        if (len < 0 || len > maxLen) throw new IOException("Invalid string frame length");
        byte[] b = new byte[len];
        in.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }

    @NonNull
    private static byte[] readBytesBounded(@NonNull DataInputStream in, int maxLen) throws IOException {
        int len = in.readInt();
        if (len < 0 || len > maxLen) throw new IOException("Invalid byte frame length");
        byte[] b = new byte[len];
        in.readFully(b);
        return b;
    }

    private static void writeBytes(@NonNull DataOutputStream out, @NonNull byte[] b) throws IOException {
        out.writeInt(b.length);
        out.write(b);
        out.flush();
    }
}
