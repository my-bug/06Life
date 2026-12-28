/* SPDX-License-Identifier: Apache-2.0
 * Negotiation reference: Copyright 2017 The Baidu Authors, Apache-2.0.
 */
package com.sixcast.receiver.core;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;

public final class SessionCrypto {
    private KeyPair pair;
    private volatile SecretKeySpec aes;
    private static final class Engine {
        SecretKeySpec key; Cipher encoder,decoder;
    }
    private final ThreadLocal<Engine> engines=new ThreadLocal<>();
    public synchronized String publicKey() throws GeneralSecurityException {
        if (pair == null) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048); pair = generator.generateKeyPair();
        }
        return Base64Codec.encode(pair.getPublic().getEncoded());
    }
    public synchronized void acceptKey(String encrypted) throws GeneralSecurityException, IOException {
        if (pair == null) throw new GeneralSecurityException("手机未先协商公钥");
        Cipher rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        rsa.init(Cipher.DECRYPT_MODE, pair.getPrivate());
        byte[] key = rsa.doFinal(Base64Codec.decode(encrypted));
        if (key.length != 16 && key.length != 24 && key.length != 32)
            throw new GeneralSecurityException("AES 会话密钥长度无效");
        aes = new SecretKeySpec(key, "AES");
        java.util.Arrays.fill(key, (byte) 0);
    }
    public boolean enabled() { return aes != null; }
    public byte[] encode(byte[] bytes) throws GeneralSecurityException { return transform(bytes, Cipher.ENCRYPT_MODE); }
    public byte[] decode(byte[] bytes) throws GeneralSecurityException { return transform(bytes, Cipher.DECRYPT_MODE); }
    private byte[] transform(byte[] bytes, int mode) throws GeneralSecurityException {
        SecretKeySpec key = aes;
        if (key == null || bytes.length == 0) return bytes;
        Engine engine=engines.get();
        if(engine==null||engine.key!=key){engine=new Engine();engine.key=key;engines.set(engine);}
        Cipher cipher=mode==Cipher.ENCRYPT_MODE?engine.encoder:engine.decoder;
        if(cipher==null){cipher=Cipher.getInstance("AES/ECB/PKCS5Padding");cipher.init(mode,key);if(mode==Cipher.ENCRYPT_MODE)engine.encoder=cipher;else engine.decoder=cipher;}
        try{return cipher.doFinal(bytes);}catch(GeneralSecurityException invalid){engines.remove();throw invalid;}
    }
}
