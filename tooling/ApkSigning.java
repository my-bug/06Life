/* SPDX-License-Identifier: Apache-2.0 */
import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;
import java.io.File;
import java.io.FileInputStream;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Collections;

public final class ApkSigning {
    public static void main(String[] args) throws Exception {
        File output;
        if (args.length == 3) {
            KeyStore store = KeyStore.getInstance("PKCS12");
            char[] password = "android".toCharArray();
            try (FileInputStream input = new FileInputStream(args[2])) { store.load(input, password); }
            ApkSigner.SignerConfig config = new ApkSigner.SignerConfig.Builder("06cast-test",
                    (PrivateKey) store.getKey("06cast", password),
                    Collections.singletonList((X509Certificate) store.getCertificate("06cast"))).build();
            output = new File(args[1]);
            new ApkSigner.Builder(Collections.singletonList(config)).setInputApk(new File(args[0]))
                    .setOutputApk(output).setV1SigningEnabled(true).setV2SigningEnabled(true)
                    .setV3SigningEnabled(true).setV4SigningEnabled(false).build().sign();
            java.util.Arrays.fill(password, '\0');
        } else if (args.length == 1) output = new File(args[0]);
        else throw new IllegalArgumentException("unsigned signed local-keystore, or signed APK");
        ApkVerifier.Result result = new ApkVerifier.Builder(output).build().verify();
        System.out.println("verified=" + result.isVerified() + " v1=" + result.isVerifiedUsingV1Scheme()
                + " v2=" + result.isVerifiedUsingV2Scheme() + " v3=" + result.isVerifiedUsingV3Scheme());
        if (!result.isVerified()) throw new IllegalStateException(result.getAllErrors().toString());
    }
}
