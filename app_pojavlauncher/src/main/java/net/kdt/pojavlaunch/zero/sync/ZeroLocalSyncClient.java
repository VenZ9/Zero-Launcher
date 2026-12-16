package net.kdt.pojavlaunch.zero.sync;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroBase64;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroContractValidator;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Local-network Zero Sync client supporting QR/code pairing handshake,
 * encrypted AES-GCM RPCs, resumable offset file downloads, and cancellation.
 */
public final class ZeroLocalSyncClient implements ZeroSyncTransport {

    private static final String COMP = "zero.sync.client";
    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 15_000;
    private static final int CHUNK_SIZE = 256 * 1024;
    private static final Gson GSON = new GsonBuilder().create();

    private final ZeroSyncPairingService mPairingService;

    public ZeroLocalSyncClient(@NonNull ZeroSyncPairingService pairingService) {
        this.mPairingService = pairingService;
    }

    @NonNull
    public ZeroResult<SyncContracts.SyncDevice> pairWithOffer(
            @NonNull ZeroSyncPairingService.PairingOffer offer,
            @Nullable String verificationCode) {
        ZeroSyncPairingService.LocalIdentity self = mPairingService.getOrCreateLocalIdentity(null);

        ZeroLocalSyncServer.WireRequest req = new ZeroLocalSyncServer.WireRequest();
        req.op = "PAIR_HELLO";
        req.clientDeviceId = self.deviceId;
        req.clientNickname = self.nickname;
        req.pairingCode = verificationCode != null ? verificationCode : offer.pairingCode;

        byte[] key = ZeroBase64.decode(offer.base64SharedKey);
        ZeroResult<ZeroLocalSyncServer.WireResponse> rpc = sendRpc(
                offer.host, offer.port, self.deviceId, key, req);
        if (rpc.isFailure()) return ZeroResult.fail(rpc.getError());
        return mPairingService.confirmPairing(offer, verificationCode);
    }

    @NonNull
    @Override
    public ZeroResult<SyncContracts.SyncManifest> fetchRemoteManifest(
            @NonNull SyncContracts.SyncDevice remoteDevice,
            @NonNull SyncContracts.SyncCategory[] categories) {
        byte[] key = mPairingService.getSharedKeyForTrustedPeer(remoteDevice.deviceId);
        if (key == null) {
            return ZeroResult.fail(ZeroError.Code.UNAUTHORIZED_PEER, COMP,
                    "Device is not paired or trust was revoked");
        }
        Endpoint ep = parseEndpoint(remoteDevice.lastKnownLocalEndpoint);
        if (ep == null) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP,
                    "No reachable local Wi-Fi endpoint recorded for " + remoteDevice.displayName);
        }

        ZeroSyncPairingService.LocalIdentity self = mPairingService.getOrCreateLocalIdentity(null);
        ZeroLocalSyncServer.WireRequest req = new ZeroLocalSyncServer.WireRequest();
        req.op = "GET_MANIFEST";
        req.clientDeviceId = self.deviceId;
        req.categories = Arrays.asList(categories);

        ZeroResult<ZeroLocalSyncServer.WireResponse> rpc = sendRpc(ep.host, ep.port, self.deviceId, key, req);
        if (rpc.isFailure()) return ZeroResult.fail(rpc.getError());

        SyncContracts.SyncManifest manifest = rpc.requireValue().manifest;
        ZeroResult<SyncContracts.SyncManifest> valid = ZeroContractValidator.validateSyncManifest(manifest);
        if (valid.isFailure()) return valid;
        return ZeroResult.ok(manifest);
    }

    @NonNull
    @Override
    public ZeroResult<Void> downloadRemoteFile(
            @NonNull SyncContracts.SyncDevice remoteDevice,
            @NonNull SyncContracts.SyncFileEntry entry,
            @NonNull File destinationPartFile,
            long resumeFromByteOffset,
            @Nullable AtomicBoolean cancelSignal,
            @Nullable TransferProgressListener chunkProgress) {
        byte[] key = mPairingService.getSharedKeyForTrustedPeer(remoteDevice.deviceId);
        if (key == null) {
            return ZeroResult.fail(ZeroError.Code.UNAUTHORIZED_PEER, COMP,
                    "Peer trust missing or revoked");
        }
        Endpoint ep = parseEndpoint(remoteDevice.lastKnownLocalEndpoint);
        if (ep == null) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Missing local endpoint");
        }
        if (!ZeroArchiveSafety.isSafeRelativePath(entry.relativePath)
                || ZeroArchiveSafety.isForbiddenCredentialPath(entry.relativePath)) {
            return ZeroResult.fail(ZeroError.Code.PATH_TRAVERSAL, COMP,
                    "Rejected unsafe manifest file path", entry.relativePath);
        }

        File parent = destinationPartFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP, "Unable to create staging directory");
        }

        long offset = Math.max(0L, resumeFromByteOffset);
        if (destinationPartFile.isFile() && destinationPartFile.length() < offset) {
            offset = destinationPartFile.length();
        }
        ZeroSyncPairingService.LocalIdentity self = mPairingService.getOrCreateLocalIdentity(null);

        try (RandomAccessFile raf = new RandomAccessFile(destinationPartFile, "rw")) {
            raf.seek(offset);
            raf.setLength(offset);

            boolean eof = false;
            while (!eof) {
                if (cancelSignal != null && cancelSignal.get()) {
                    return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_OPERATION, COMP, "Transfer cancelled by user");
                }
                ZeroLocalSyncServer.WireRequest req = new ZeroLocalSyncServer.WireRequest();
                req.op = "GET_FILE_CHUNK";
                req.clientDeviceId = self.deviceId;
                req.relativePath = entry.relativePath;
                req.offset = offset;
                req.chunkSize = CHUNK_SIZE;

                ZeroResult<ZeroLocalSyncServer.WireResponse> rpc = sendRpc(ep.host, ep.port, self.deviceId, key, req);
                if (rpc.isFailure()) return ZeroResult.fail(rpc.getError());

                ZeroLocalSyncServer.WireResponse resp = rpc.requireValue();
                if (resp.chunkBytes != null && resp.chunkBytes.length > 0) {
                    raf.write(resp.chunkBytes);
                    offset += resp.chunkBytes.length;
                } else if (!resp.eof) {
                    return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP,
                            "Peer returned an empty chunk before EOF for " + entry.relativePath);
                }
                eof = resp.eof || offset >= entry.sizeBytes;
                if (chunkProgress != null) {
                    chunkProgress.onProgress(0, 1, offset, entry.sizeBytes, entry.relativePath);
                }
            }
        } catch (IOException e) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                    "Failed writing staging file " + entry.relativePath, e));
        }

        // Strict integrity check: SHA-256 of completed staged file must match manifest.
        try {
            String actualSha = ZeroArchiveSafety.sha256File(destinationPartFile);
            if (!actualSha.equalsIgnoreCase(entry.sha256)) {
                return ZeroResult.fail(ZeroError.Code.CORRUPT_CHECKSUM, COMP,
                        "SHA-256 verification failed for " + entry.relativePath);
            }
        } catch (IOException e) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                    "Failed verifying downloaded checksum", e));
        }

        return ZeroResult.ok(null);
    }

    @NonNull
    private ZeroResult<ZeroLocalSyncServer.WireResponse> sendRpc(@NonNull String host,
                                                                 int port,
                                                                 @NonNull String selfDeviceId,
                                                                 @NonNull byte[] key,
                                                                 @NonNull ZeroLocalSyncServer.WireRequest req) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            DataInputStream in = new DataInputStream(socket.getInputStream());

            byte[] idBytes = selfDeviceId.getBytes(StandardCharsets.UTF_8);
            byte[] plainReq = GSON.toJson(req).getBytes(StandardCharsets.UTF_8);
            byte[] encReq = mPairingService.encryptAesGcm(key, plainReq);

            out.writeInt(idBytes.length);
            out.write(idBytes);
            out.writeInt(encReq.length);
            out.write(encReq);
            out.flush();

            int respLen = in.readInt();
            if (respLen <= 0 || respLen > 2 * 1024 * 1024) {
                return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, "Invalid response frame size");
            }
            byte[] respBytes = new byte[respLen];
            in.readFully(respBytes);

            ZeroLocalSyncServer.WireResponse resp;
            try {
                byte[] dec = mPairingService.decryptAesGcm(key, respBytes);
                resp = GSON.fromJson(new String(dec, StandardCharsets.UTF_8), ZeroLocalSyncServer.WireResponse.class);
            } catch (Throwable notEncrypted) {
                // Server may return an unencrypted error when authentication failed pre-decrypt,
                // but an unauthenticated "ok" response could be injected by an on-LAN attacker.
                resp = GSON.fromJson(new String(respBytes, StandardCharsets.UTF_8), ZeroLocalSyncServer.WireResponse.class);
                if (resp != null && resp.ok) {
                    return ZeroResult.fail(ZeroError.Code.UNAUTHORIZED_PEER, COMP,
                            "Rejected unauthenticated plaintext response from peer");
                }
            }
            if (resp == null) {
                return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, "Empty response");
            }
            if (!resp.ok) {
                ZeroError.Code code = parseErrorCode(resp.errorCode);
                return ZeroResult.fail(code, COMP,
                        resp.errorMessage != null ? resp.errorMessage : "Peer rejected request");
            }
            return ZeroResult.ok(resp);
        } catch (SocketTimeoutException te) {
            return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP,
                    "Connection timed out reaching " + host + ":" + port
                            + ". Make sure both devices are on the same Wi-Fi or hotspot.");
        } catch (IOException e) {
            return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP,
                    "Cannot reach peer at " + host + ":" + port
                            + ". Verify both devices share the same local network (" + e.getMessage() + ").");
        } catch (Throwable t) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.INTERNAL_ERROR, COMP,
                    "Local sync RPC failed", t));
        }
    }

    @NonNull
    private static ZeroError.Code parseErrorCode(@Nullable String raw) {
        if (raw == null) return ZeroError.Code.IO_ERROR;
        try {
            return ZeroError.Code.valueOf(raw);
        } catch (Throwable ignored) {
            return ZeroError.Code.IO_ERROR;
        }
    }

    private static final class Endpoint {
        final String host;
        final int port;
        Endpoint(String h, int p) { host = h; port = p; }
    }

    @Nullable
    private static Endpoint parseEndpoint(@Nullable String endpoint) {
        if (endpoint == null) return null;
        int idx = endpoint.lastIndexOf(':');
        if (idx <= 0 || idx >= endpoint.length() - 1) return null;
        try {
            String host = endpoint.substring(0, idx).trim();
            int port = Integer.parseInt(endpoint.substring(idx + 1).trim());
            return (!host.isEmpty() && port > 0) ? new Endpoint(host, port) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
