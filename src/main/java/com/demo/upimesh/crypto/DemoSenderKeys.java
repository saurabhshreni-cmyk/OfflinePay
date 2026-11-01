package com.demo.upimesh.crypto;

import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Ephemeral identities for simulated senders, not human login credentials. */
@Component
public class DemoSenderKeys {
    private static final byte[] DOMAIN = "OfflinePay packet v1\0".getBytes(StandardCharsets.UTF_8);
    private final Map<String, KeyPair> keys = new ConcurrentHashMap<>();

    public void register(String sender) throws GeneralSecurityException {
        keys.putIfAbsent(sender, KeyPairGenerator.getInstance("Ed25519").generateKeyPair());
    }

    public String sign(String sender, String ciphertext) throws GeneralSecurityException {
        KeyPair pair = keys.get(sender);
        if (pair == null) throw new IllegalArgumentException("Unknown demo sender");
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(pair.getPrivate());
        signature.update(DOMAIN);
        signature.update(Base64.getDecoder().decode(ciphertext));
        return Base64.getEncoder().encodeToString(signature.sign());
    }

    public boolean verify(String sender, String ciphertext, String encodedSignature) {
        if (sender == null || encodedSignature == null || encodedSignature.length() > 128) return false;
        KeyPair pair = keys.get(sender);
        if (pair == null) return false;
        try {
            Signature signature = Signature.getInstance("Ed25519");
            signature.initVerify(pair.getPublic());
            signature.update(DOMAIN);
            signature.update(Base64.getDecoder().decode(ciphertext));
            return signature.verify(Base64.getDecoder().decode(encodedSignature));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return false;
        }
    }
}
