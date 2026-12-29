import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Makes and uses the Ed25519 keys of the hub's releases. It needs only Java 21, no library:
 *
 * <pre>
 * java scripts/HubKeys.java new PRIVATE_FILE        writes a new private key, prints the public one
 * java scripts/HubKeys.java sign FILE               reads a private key from the input, writes FILE.sig
 * java scripts/HubKeys.java check PUBLIC_KEY FILE   fails if the key has not signed FILE
 * </pre>
 *
 * Keys are one line of Base64: PKCS#8 for private keys, and X.509 for public ones.
 */
public class HubKeys {
    private static final String ALGORITHM = "Ed25519";

    public static void main(String[] args) throws IOException, GeneralSecurityException {
        String command = args.length == 0 ? "" : args[0];
        if (command.equals("new") && args.length == 2) {
            create(Path.of(args[1]));
        } else if (command.equals("sign") && args.length == 2) {
            sign(Path.of(args[1]));
        } else if (command.equals("check") && args.length == 3) {
            check(args[1], Path.of(args[2]));
        } else {
            fail("Use: new PRIVATE_FILE, sign FILE, or check PUBLIC_KEY FILE");
        }
    }

    /** Never replaces a file, because the key in it could be the only copy. */
    private static void create(Path file) throws IOException, GeneralSecurityException {
        KeyPair pair = KeyPairGenerator.getInstance(ALGORITHM).generateKeyPair();
        var ownerOnly = PosixFilePermissions.fromString("rw-------");
        Files.createFile(file, PosixFilePermissions.asFileAttribute(ownerOnly));
        Files.writeString(file, encode(pair.getPrivate().getEncoded()) + "\n");
        System.out.println(encode(pair.getPublic().getEncoded()));
    }

    /** The private key comes from the input, so it is not in the list of processes. */
    private static void sign(Path file) throws IOException, GeneralSecurityException {
        String text = new String(System.in.readAllBytes()).strip();
        if (text.isEmpty()) fail("There is no private key in the input.");
        PrivateKey key =
                KeyFactory.getInstance(ALGORITHM).generatePrivate(new PKCS8EncodedKeySpec(decode(text)));
        Signature signature = Signature.getInstance(ALGORITHM);
        signature.initSign(key);
        signature.update(Files.readAllBytes(file));
        Files.write(signatureOf(file), signature.sign());
    }

    private static void check(String publicKey, Path file)
            throws IOException, GeneralSecurityException {
        PublicKey key =
                KeyFactory.getInstance(ALGORITHM)
                        .generatePublic(new X509EncodedKeySpec(decode(publicKey.strip())));
        Signature signature = Signature.getInstance(ALGORITHM);
        signature.initVerify(key);
        signature.update(Files.readAllBytes(file));
        if (!signature.verify(Files.readAllBytes(signatureOf(file)))) {
            fail("The key has not signed " + file + ".");
        }
    }

    private static Path signatureOf(Path file) {
        return file.resolveSibling(file.getFileName() + ".sig");
    }

    private static String encode(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    /** The message of Java would contain a part of the key. */
    private static byte[] decode(String text) {
        try {
            return Base64.getDecoder().decode(text);
        } catch (IllegalArgumentException error) {
            fail("The key is not Base64.");
            throw error;
        }
    }

    private static void fail(String why) {
        System.err.println(why);
        System.exit(1);
    }
}
