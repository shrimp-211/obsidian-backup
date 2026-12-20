package com.obsidian.backup.common;

import com.obsidian.backup.common.engine.ObjectStore;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.*;
import java.util.Base64;

/**
 * Ed25519 snapshot-manifest signing (Java implementation mirroring the Rust
 * sidecar's SnapshotSigner).
 *
 * A snapshot manifest is signed on commit; restore/verify re-check the
 * signature so offline tampering is detected. The key pair persists under
 * {@code .obsidian/keys/sign.key} (+ {@code .pub}).
 */
public final class SnapshotSigner {

    private final KeyPair keyPair;

    private SnapshotSigner(KeyPair keyPair) {
        this.keyPair = keyPair;
    }

    /** Verification-only access for SSH serving and off-site copies. */
    static SnapshotSigner verifier(byte[] encoded) throws IOException {
        try {
            var spec = new java.security.spec.X509EncodedKeySpec(encoded);
            return new SnapshotSigner(new KeyPair(KeyFactory.getInstance("Ed25519").generatePublic(spec), null));
        } catch (GeneralSecurityException e) {
            throw new IOException("Invalid snapshot public key", e);
        }
    }

    /** Load (or generate and persist) the signing key pair. */
    public static SnapshotSigner loadOrCreate(Path serverRoot) throws IOException {
        Path keysDir = serverRoot.resolve(".obsidian/keys");
        Path keyPath = keysDir.resolve("sign.key");
        Files.createDirectories(keysDir);

        if (Files.exists(keyPath)) {
            // Older Rust installations use a raw seed at the Java PKCS#8 path.
            // Do not rotate or convert it. Keep the original snapshot identity intact.
            if (Files.size(keyPath) == 32) {
                throw new IOException("Raw Sidecar key at " + keyPath +
                    ". Keep this key and set obsidian.storage_root to a separate Java repository.");
            }
            byte[] raw = Files.readAllBytes(keyPath);
            try {
                KeyFactory kf = KeyFactory.getInstance("Ed25519");
                PrivateKey priv = kf.generatePrivate(new java.security.spec.PKCS8EncodedKeySpec(raw));
                PublicKey pub = kf.generatePublic(
                    new java.security.spec.X509EncodedKeySpec(Files.readAllBytes(keysDir.resolve("sign.pub"))));
                SnapshotSigner signer = new SnapshotSigner(new KeyPair(pub, priv));
                if (!signer.verify(pub.getEncoded(), signer.sign(pub.getEncoded()))) throw new IOException("Mismatched signing key pair");
                return signer;
            } catch (Exception e) {
                throw new IOException("Failed to load Ed25519 key", e);
            }
        }

        if (Files.exists(keysDir.resolve("sign.pub"))) {
            throw new IOException("Missing signing key or read-only replica");
        }
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("Ed25519");
            KeyPair kp = kpg.generateKeyPair();
            ObjectStore.atomicWrite(keyPath, kp.getPrivate().getEncoded());
            ObjectStore.atomicWrite(keysDir.resolve("sign.pub"), kp.getPublic().getEncoded());
            return new SnapshotSigner(kp);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("Ed25519 unavailable", e);
        }
    }

    /** Sign bytes with Ed25519, returning a base64 signature. */
    public String sign(byte[] data) throws IOException {
        try {
            Signature sig = Signature.getInstance("Ed25519");
            sig.initSign(keyPair.getPrivate());
            sig.update(data);
            return Base64.getEncoder().encodeToString(sig.sign());
        } catch (Exception e) {
            throw new IOException("Signing failed", e);
        }
    }

    /** Verify a base64 signature over the given data. */
    public boolean verify(byte[] data, String signatureB64) {
        try {
            Signature sig = Signature.getInstance("Ed25519");
            sig.initVerify(keyPair.getPublic());
            sig.update(data);
            return sig.verify(Base64.getDecoder().decode(signatureB64));
        } catch (Exception e) {
            return false;
        }
    }

    public byte[] publicKey() {
        return keyPair.getPublic().getEncoded();
    }
}
