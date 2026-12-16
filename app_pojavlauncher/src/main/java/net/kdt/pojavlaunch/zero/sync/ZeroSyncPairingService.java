package net.kdt.pojavlaunch.zero.sync;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroBase64;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroJsonStore;
import net.kdt.pojavlaunch.zero.core.ZeroOperationLog;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;

import java.io.File;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Manages short-lived local device pairing payloads, platform AES-GCM / HMAC-SHA256
 * shared keys, explicit peer trust persistence, and immediate revocation.
 * Collects zero hardware identifiers (uses random local UUID + editable nickname).
 */
public final class ZeroSyncPairingService {

    private static final String COMP = "zero.sync.pairing";
    private static final String DEVICE_IDENTITY_FILE = "local_device.json";
    private static final String PAIRED_KEYS_FILE = "paired_secrets.json";
    public static final long DEFAULT_PAIRING_TTL_MS = 5 * 60 * 1000L;
    private static final int GCM_IV_LEN = 12;
    private static final int GCM_TAG_BITS = 128;

    @Keep
    public static final class LocalIdentity {
        public int schemaVersion = 1;
        public String deviceId;
        public String nickname;
    }

    @Keep
    public static final class PairingOffer {
        public String deviceId;
        public String nickname;
        public String host;
        public int port;
        public String base64SharedKey;
        public String keyFingerprintSha256;
        public long expiresAtEpochMs;
        public String pairingCode;
    }

    @Keep
    public static final class SecretRegistry {
        public int schemaVersion = 1;
        public Map<String, String> deviceIdToBase64Key = new LinkedHashMap<>();
    }

    private final ZeroStorageRoots mRoots;
    private final ZeroJsonStore mJsonStore;
    private final SecureRandom mRandom = new SecureRandom();

    public ZeroSyncPairingService(@NonNull ZeroStorageRoots roots) {
        this(roots, new ZeroJsonStore());
    }

    public ZeroSyncPairingService(@NonNull ZeroStorageRoots roots, @NonNull ZeroJsonStore jsonStore) {
        this.mRoots = roots;
        this.mJsonStore = jsonStore;
    }

    @NonNull
    public synchronized LocalIdentity getOrCreateLocalIdentity(@Nullable String preferredNickname) {
        File idFile = new File(mRoots.syncDir(), DEVICE_IDENTITY_FILE);
        ZeroResult<LocalIdentity> existing = mJsonStore.readVersioned(
                idFile, "zero.sync.local_identity", 1, LocalIdentity.class, null);
        if (existing.isSuccess() && ZeroId.isSafeIdentifier(existing.requireValue().deviceId)) {
            LocalIdentity id = existing.requireValue();
            if (preferredNickname != null && !preferredNickname.trim().isEmpty()
                    && !preferredNickname.trim().equals(id.nickname)) {
                id.nickname = preferredNickname.trim();
                mJsonStore.writeVersioned(idFile, "zero.sync.local_identity", 1, id);
            }
            return id;
        }
        LocalIdentity created = new LocalIdentity();
        created.deviceId = "zdev_" + ZeroId.newUuid().replace("-", "").substring(0, 16);
        created.nickname = (preferredNickname == null || preferredNickname.trim().isEmpty())
                ? "Zero Device" : preferredNickname.trim();
        mJsonStore.writeVersioned(idFile, "zero.sync.local_identity", 1, created);
        return created;
    }

    @NonNull
    public PairingOffer createShortLivedOffer(@NonNull String host, int port, long ttlMs) {
        LocalIdentity self = getOrCreateLocalIdentity(null);
        byte[] keyBytes = new byte[32];
        mRandom.nextBytes(keyBytes);
        String b64Key = encodeBase64Url(keyBytes);

        PairingOffer offer = new PairingOffer();
        offer.deviceId = self.deviceId;
        offer.nickname = self.nickname;
        offer.host = host;
        offer.port = port;
        offer.base64SharedKey = b64Key;
        offer.keyFingerprintSha256 = ZeroArchiveSafety.sha256Hex(keyBytes);
        offer.expiresAtEpochMs = System.currentTimeMillis() + (ttlMs > 0 ? ttlMs : DEFAULT_PAIRING_TTL_MS);
        int codeNum = Math.abs(mRandom.nextInt(900000)) + 100000;
        offer.pairingCode = String.valueOf(codeNum);
        return offer;
    }

    @NonNull
    public static String encodeOfferUri(@NonNull PairingOffer offer) {
        try {
            return "zerosync://pair"
                    + "?d=" + URLEncoder.encode(offer.deviceId, "UTF-8")
                    + "&n=" + URLEncoder.encode(offer.nickname, "UTF-8")
                    + "&h=" + URLEncoder.encode(offer.host, "UTF-8")
                    + "&p=" + offer.port
                    + "&k=" + URLEncoder.encode(offer.base64SharedKey, "UTF-8")
                    + "&exp=" + offer.expiresAtEpochMs
                    + "&c=" + URLEncoder.encode(offer.pairingCode, "UTF-8");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @NonNull
    public static ZeroResult<PairingOffer> parseOfferUri(@Nullable String uri) {
        if (uri == null || !uri.startsWith("zerosync://pair?")) {
            return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, "Invalid Zero Sync pairing URI");
        }
        try {
            String query = uri.substring("zerosync://pair?".length());
            Map<String, String> params = new LinkedHashMap<>();
            for (String pair : query.split("&")) {
                int idx = pair.indexOf('=');
                if (idx <= 0) continue;
                params.put(pair.substring(0, idx), URLDecoder.decode(pair.substring(idx + 1), "UTF-8"));
            }
            PairingOffer offer = new PairingOffer();
            offer.deviceId = params.get("d");
            offer.nickname = params.get("n");
            offer.host = params.get("h");
            offer.port = Integer.parseInt(params.get("p"));
            offer.base64SharedKey = params.get("k");
            offer.expiresAtEpochMs = Long.parseLong(params.get("exp"));
            offer.pairingCode = params.get("c");
            if (!ZeroId.isSafeIdentifier(offer.deviceId) || offer.host == null || offer.port <= 0
                    || offer.pairingCode == null || offer.pairingCode.trim().isEmpty()) {
                return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Incomplete pairing URI fields");
            }
            byte[] keyBytes = decodeBase64Url(offer.base64SharedKey);
            if (keyBytes.length != 32) {
                return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Invalid pairing key length");
            }
            offer.keyFingerprintSha256 = ZeroArchiveSafety.sha256Hex(keyBytes);
            return ZeroResult.ok(offer);
        } catch (Throwable t) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.MALFORMED_DATA, COMP, "Failed parsing pairing URI", t));
        }
    }

    @NonNull
    public ZeroResult<SyncContracts.SyncDevice> confirmPairing(@NonNull PairingOffer offer,
                                                               @Nullable String userEnteredCode) {
        if (System.currentTimeMillis() > offer.expiresAtEpochMs) {
            return ZeroResult.fail(ZeroError.Code.UNAUTHORIZED_PEER, COMP,
                    "Pairing QR/code expired; ask peer to generate a fresh code");
        }
        if (offer.pairingCode == null || userEnteredCode == null
                || !offer.pairingCode.equals(userEnteredCode.trim())) {
            return ZeroResult.fail(ZeroError.Code.UNAUTHORIZED_PEER, COMP,
                    "Verification code mismatch; pairing aborted");
        }

        byte[] keyBytes = decodeBase64Url(offer.base64SharedKey);
        if (keyBytes.length != 32) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Invalid shared key");
        }

        SyncContracts.SyncDevice dev = new SyncContracts.SyncDevice();
        dev.deviceId = offer.deviceId;
        dev.displayName = offer.nickname == null || offer.nickname.isEmpty() ? offer.deviceId : offer.nickname;
        dev.publicKeyFingerprint = ZeroArchiveSafety.sha256Hex(keyBytes);
        dev.pairedAtEpochMs = System.currentTimeMillis();
        dev.trusted = true;
        dev.lastKnownLocalEndpoint = offer.host + ":" + offer.port;

        saveTrustedDeviceAndKey(dev, offer.base64SharedKey);
        ZeroOperationLog.global().info(COMP, "pair", "Paired device " + dev.deviceId);
        return ZeroResult.ok(dev);
    }

    /** Registers reciprocal trust on the peer that generated the pairing offer. */
    @NonNull
    public SyncContracts.SyncDevice acceptRemoteOffererPeer(@NonNull String remoteDeviceId,
                                                            @NonNull String remoteName,
                                                            @Nullable String endpoint,
                                                            @NonNull PairingOffer localOffer) {
        SyncContracts.SyncDevice dev = new SyncContracts.SyncDevice();
        dev.deviceId = remoteDeviceId;
        dev.displayName = remoteName;
        dev.publicKeyFingerprint = localOffer.keyFingerprintSha256;
        dev.pairedAtEpochMs = System.currentTimeMillis();
        dev.trusted = true;
        dev.lastKnownLocalEndpoint = endpoint;
        saveTrustedDeviceAndKey(dev, localOffer.base64SharedKey);
        return dev;
    }

    @NonNull
    public synchronized ZeroResult<Void> renameDevice(@NonNull String deviceId, @NonNull String newDisplayName) {
        if (newDisplayName.trim().isEmpty()) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Device nickname cannot be empty");
        }
        File target = new File(devicesDir(), ZeroId.sanitizeSlug(deviceId, "dev") + ".json");
        ZeroResult<SyncContracts.SyncDevice> loaded = mJsonStore.readVersioned(
                target, SyncContracts.CONTRACT_DEVICE, SyncContracts.SCHEMA_VERSION,
                SyncContracts.SyncDevice.class, null);
        if (loaded.isFailure()) return ZeroResult.fail(loaded.getError());
        SyncContracts.SyncDevice dev = loaded.requireValue();
        dev.displayName = newDisplayName.trim();
        mJsonStore.writeVersioned(target, SyncContracts.CONTRACT_DEVICE, SyncContracts.SCHEMA_VERSION, dev);
        return ZeroResult.ok(null);
    }

    @NonNull
    public synchronized ZeroResult<Void> disconnectDevice(@NonNull String deviceId) {
        File target = new File(devicesDir(), ZeroId.sanitizeSlug(deviceId, "dev") + ".json");
        ZeroResult<SyncContracts.SyncDevice> loaded = mJsonStore.readVersioned(
                target, SyncContracts.CONTRACT_DEVICE, SyncContracts.SCHEMA_VERSION,
                SyncContracts.SyncDevice.class, null);
        if (loaded.isFailure()) return ZeroResult.fail(loaded.getError());
        SyncContracts.SyncDevice dev = loaded.requireValue();
        dev.lastKnownLocalEndpoint = null;
        mJsonStore.writeVersioned(target, SyncContracts.CONTRACT_DEVICE, SyncContracts.SCHEMA_VERSION, dev);
        return ZeroResult.ok(null);
    }

    @NonNull
    public synchronized ZeroResult<Void> deleteDeviceRecord(@NonNull String deviceId) {
        revokeDevice(deviceId);
        File target = new File(devicesDir(), ZeroId.sanitizeSlug(deviceId, "dev") + ".json");
        File bak = ZeroJsonStore.backupFile(target);
        if (bak.exists()) //noinspection ResultOfMethodCallIgnored
            bak.delete();
        if (target.exists() && !target.delete()) {
            return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP, "Failed deleting device record");
        }
        return ZeroResult.ok(null);
    }

    public synchronized int pruneStaleDevices(long staleThresholdMs) {
        long cutoff = System.currentTimeMillis() - staleThresholdMs;
        int removed = 0;
        for (SyncContracts.SyncDevice d : listDevices(false)) {
            long lastSeen = Math.max(d.pairedAtEpochMs, d.lastSyncAtEpochMs);
            if (!d.trusted && lastSeen < cutoff) {
                if (deleteDeviceRecord(d.deviceId).isSuccess()) removed++;
            }
        }
        return removed;
    }

    @NonNull
    public synchronized ZeroResult<Void> revokeDevice(@NonNull String deviceId) {
        File devicesDir = devicesDir();
        File target = new File(devicesDir, ZeroId.sanitizeSlug(deviceId, "dev") + ".json");
        if (target.exists()) {
            ZeroResult<SyncContracts.SyncDevice> loaded = mJsonStore.readVersioned(
                    target, SyncContracts.CONTRACT_DEVICE, SyncContracts.SCHEMA_VERSION,
                    SyncContracts.SyncDevice.class, null);
            if (loaded.isSuccess()) {
                SyncContracts.SyncDevice dev = loaded.requireValue();
                dev.trusted = false;
                mJsonStore.writeVersioned(target, SyncContracts.CONTRACT_DEVICE, SyncContracts.SCHEMA_VERSION, dev);
            }
        }
        SecretRegistry reg = loadSecrets();
        reg.deviceIdToBase64Key.remove(deviceId);
        mJsonStore.writeVersioned(new File(mRoots.syncDir(), PAIRED_KEYS_FILE), "zero.sync.secrets", 1, reg);
        ZeroOperationLog.global().info(COMP, "revoke", "Revoked pairing trust for " + deviceId);
        return ZeroResult.ok(null);
    }

    @NonNull
    public synchronized List<SyncContracts.SyncDevice> listDevices(boolean trustedOnly) {
        File dir = devicesDir();
        if (!dir.exists()) return Collections.emptyList();
        File[] files = dir.listFiles((d, n) -> n.endsWith(".json"));
        if (files == null || files.length == 0) return Collections.emptyList();
        Arrays.sort(files);
        List<SyncContracts.SyncDevice> out = new ArrayList<>();
        for (File f : files) {
            ZeroResult<SyncContracts.SyncDevice> r = mJsonStore.readVersioned(
                    f, SyncContracts.CONTRACT_DEVICE, SyncContracts.SCHEMA_VERSION,
                    SyncContracts.SyncDevice.class, null);
            if (r.isSuccess()) {
                SyncContracts.SyncDevice dev = r.requireValue();
                if (!trustedOnly || dev.trusted) out.add(dev);
            }
        }
        return out;
    }

    @Nullable
    public synchronized SyncContracts.SyncDevice getTrustedDevice(@NonNull String deviceId) {
        File target = new File(devicesDir(), ZeroId.sanitizeSlug(deviceId, "dev") + ".json");
        ZeroResult<SyncContracts.SyncDevice> res = mJsonStore.readVersioned(
                target, SyncContracts.CONTRACT_DEVICE, SyncContracts.SCHEMA_VERSION,
                SyncContracts.SyncDevice.class, null);
        if (res.isFailure() || !res.requireValue().trusted) return null;
        return res.requireValue();
    }

    @Nullable
    public synchronized byte[] getSharedKeyForTrustedPeer(@NonNull String deviceId) {
        if (getTrustedDevice(deviceId) == null) return null;
        SecretRegistry reg = loadSecrets();
        String b64 = reg.deviceIdToBase64Key.get(deviceId);
        return b64 == null ? null : decodeBase64Url(b64);
    }

    public synchronized void updateDeviceLastSync(@NonNull String deviceId, @Nullable String endpoint) {
        SyncContracts.SyncDevice dev = getTrustedDevice(deviceId);
        if (dev == null) return;
        dev.lastSyncAtEpochMs = System.currentTimeMillis();
        if (endpoint != null && !endpoint.trim().isEmpty()) {
            dev.lastKnownLocalEndpoint = endpoint.trim();
        }
        mJsonStore.writeVersioned(
                new File(devicesDir(), ZeroId.sanitizeSlug(deviceId, "dev") + ".json"),
                SyncContracts.CONTRACT_DEVICE, SyncContracts.SCHEMA_VERSION, dev);
    }

    @NonNull
    public byte[] computeHmacSha256(@NonNull byte[] key, @NonNull byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    @NonNull
    public byte[] encryptAesGcm(@NonNull byte[] key, @NonNull byte[] plaintext) throws GeneralSecurityException {
        byte[] iv = new byte[GCM_IV_LEN];
        mRandom.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
        byte[] ciphertext = cipher.doFinal(plaintext);
        byte[] packet = new byte[GCM_IV_LEN + ciphertext.length];
        System.arraycopy(iv, 0, packet, 0, GCM_IV_LEN);
        System.arraycopy(ciphertext, 0, packet, GCM_IV_LEN, ciphertext.length);
        return packet;
    }

    @NonNull
    public byte[] decryptAesGcm(@NonNull byte[] key, @NonNull byte[] packet) throws GeneralSecurityException {
        if (packet.length <= GCM_IV_LEN) {
            throw new GeneralSecurityException("Truncated AES-GCM frame");
        }
        byte[] iv = Arrays.copyOfRange(packet, 0, GCM_IV_LEN);
        byte[] cipherBytes = Arrays.copyOfRange(packet, GCM_IV_LEN, packet.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
        return cipher.doFinal(cipherBytes);
    }

    private synchronized void saveTrustedDeviceAndKey(@NonNull SyncContracts.SyncDevice dev, @NonNull String b64Key) {
        File devFile = new File(devicesDir(), ZeroId.sanitizeSlug(dev.deviceId, "dev") + ".json");
        mJsonStore.writeVersioned(devFile, SyncContracts.CONTRACT_DEVICE, SyncContracts.SCHEMA_VERSION, dev);
        SecretRegistry reg = loadSecrets();
        reg.deviceIdToBase64Key.put(dev.deviceId, b64Key);
        mJsonStore.writeVersioned(new File(mRoots.syncDir(), PAIRED_KEYS_FILE), "zero.sync.secrets", 1, reg);
    }

    @NonNull
    private SecretRegistry loadSecrets() {
        ZeroResult<SecretRegistry> res = mJsonStore.readVersioned(
                new File(mRoots.syncDir(), PAIRED_KEYS_FILE), "zero.sync.secrets", 1, SecretRegistry.class, null);
        return res.isSuccess() ? res.requireValue() : new SecretRegistry();
    }

    @NonNull
    private File devicesDir() {
        return new File(mRoots.syncDir(), "devices");
    }

    @NonNull
    private static String encodeBase64Url(@NonNull byte[] raw) {
        return ZeroBase64.encodeUrlNoPad(raw);
    }

    @NonNull
    private static byte[] decodeBase64Url(@Nullable String b64) {
        return ZeroBase64.decode(b64);
    }
}
