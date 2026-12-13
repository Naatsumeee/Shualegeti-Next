import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * Pure JDK 17 Ed25519 helper for Shualegeti-Next plugin signing.
 * Stores raw 32-byte keys (Base64) compatible with Google Tink Ed25519Sign/Ed25519Verify.
 *
 * Usage:
 *   java scripts/Ed25519Tool.java keygen <privPath> <pubPath>
 *   java scripts/Ed25519Tool.java sign <privPath> <payloadFile> <outSigFile>
 *   java scripts/Ed25519Tool.java verify <pubBase64> <payloadFile> <sigFile>
 */
public class Ed25519Tool {
    // ASN.1 DER prefixes for Ed25519 (RFC 8410)
    private static final byte[] PKCS8_PREFIX = new byte[] {
        0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06,
        0x03, 0x2b, 0x65, 0x70, 0x04, 0x22, 0x04, 0x20
    };
    private static final byte[] X509_PREFIX = new byte[] {
        0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65,
        0x70, 0x03, 0x21, 0x00
    };

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            throw new IllegalArgumentException("Missing command: keygen | sign | verify");
        }
        switch (args[0]) {
            case "keygen" -> keygen(Path.of(args[1]), Path.of(args[2]));
            case "sign" -> sign(Path.of(args[1]), Path.of(args[2]), Path.of(args[3]));
            case "verify" -> verify(args[1], Path.of(args[2]), Path.of(args[3]));
            default -> throw new IllegalArgumentException("Unknown command: " + args[0]);
        }
    }

    private static void keygen(Path privPath, Path pubPath) throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("Ed25519");
        KeyPair kp = kpg.generateKeyPair();
        byte[] pkcs8 = kp.getPrivate().getEncoded();
        byte[] x509 = kp.getPublic().getEncoded();
        byte[] rawPriv = Arrays.copyOfRange(pkcs8, pkcs8.length - 32, pkcs8.length);
        byte[] rawPub = Arrays.copyOfRange(x509, x509.length - 32, x509.length);
        Base64.Encoder enc = Base64.getEncoder();
        Files.createDirectories(privPath.getParent());
        Files.createDirectories(pubPath.getParent());
        Files.writeString(privPath, enc.encodeToString(rawPriv) + "\n", StandardCharsets.UTF_8);
        Files.writeString(pubPath, enc.encodeToString(rawPub) + "\n", StandardCharsets.UTF_8);
        System.out.println("PUBLIC_KEY=" + enc.encodeToString(rawPub));
    }

    private static void sign(Path privPath, Path payloadFile, Path outSigFile) throws Exception {
        byte[] rawPriv = Base64.getDecoder().decode(Files.readString(privPath, StandardCharsets.UTF_8).trim());
        if (rawPriv.length != 32) {
            throw new IllegalArgumentException("Expected 32-byte raw private key, got " + rawPriv.length);
        }
        byte[] pkcs8 = new byte[PKCS8_PREFIX.length + 32];
        System.arraycopy(PKCS8_PREFIX, 0, pkcs8, 0, PKCS8_PREFIX.length);
        System.arraycopy(rawPriv, 0, pkcs8, PKCS8_PREFIX.length, 32);
        PrivateKey priv = KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
        Signature sig = Signature.getInstance("Ed25519");
        sig.initSign(priv);
        sig.update(Files.readAllBytes(payloadFile));
        byte[] signatureBytes = sig.sign();
        Files.writeString(outSigFile, Base64.getEncoder().encodeToString(signatureBytes) + "\n", StandardCharsets.UTF_8);
    }

    private static void verify(String pubBase64, Path payloadFile, Path sigFile) throws Exception {
        byte[] rawPub = Base64.getDecoder().decode(pubBase64.trim());
        if (rawPub.length != 32) {
            throw new IllegalArgumentException("Expected 32-byte raw public key, got " + rawPub.length);
        }
        byte[] x509 = new byte[X509_PREFIX.length + 32];
        System.arraycopy(X509_PREFIX, 0, x509, 0, X509_PREFIX.length);
        System.arraycopy(rawPub, 0, x509, X509_PREFIX.length, 32);
        PublicKey pub = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(x509));
        Signature sig = Signature.getInstance("Ed25519");
        sig.initVerify(pub);
        sig.update(Files.readAllBytes(payloadFile));
        byte[] sigBytes = Base64.getDecoder().decode(Files.readString(sigFile, StandardCharsets.UTF_8).trim());
        if (!sig.verify(sigBytes)) {
            throw new SecurityException("Ed25519 signature verification failed");
        }
        System.out.println("VERIFIED_OK");
    }
}
