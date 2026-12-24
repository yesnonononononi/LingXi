package com.summit.lx.ssh.infrastructure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.util.Base64;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BundleSignatureVerifierTest {

    @TempDir
    Path tempDir;

    @Test
    void verifiesValidEd25519SignatureAndRejectsTampering() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] payload = "{\"schemaVersion\":1,\"version\":\"0.0.35\"}".getBytes(StandardCharsets.UTF_8);

        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(pair.getPrivate());
        signer.update(payload);
        String sig = Base64.getEncoder().encodeToString(signer.sign());

        BundleSignatureVerifier verifier = new BundleSignatureVerifier(pair.getPublic());
        assertTrue(verifier.verifySignature(payload, sig));

        byte[] tampered = payload.clone();
        tampered[tampered.length - 2] = '6';
        assertFalse(verifier.verifySignature(tampered, sig), "篡改单字节必须拒签");
        assertFalse(verifier.verifySignature(payload, "not-valid-base64!!!"));
        assertFalse(verifier.verifySignature(payload, ""));
    }

    @Test
    void verifiesFileSha256() throws Exception {
        Path file = tempDir.resolve("bundle.tar.gz");
        byte[] data = "lingxi-bundle-payload".getBytes(StandardCharsets.UTF_8);
        Files.write(file, data);
        String expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));

        BundleSignatureVerifier verifier = new BundleSignatureVerifier();
        assertTrue(verifier.verifySha256(file, expected));
        assertFalse(verifier.verifySha256(file, "0".repeat(64)));
        assertFalse(verifier.verifySha256(file, "invalid-hex"));
    }
}
