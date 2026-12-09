package iq.mustamsakati.rebuild;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** PDF 2.0 Standard Security Handler, revision 6. */
final class PdfPassword {
    private static final byte[] ZERO_IV = new byte[16];
    private static final int PERMISSIONS = -4;
    private final SecureRandom random = new SecureRandom();
    private final byte[] fileKey = random(32);
    private final byte[] fileId = random(16);
    private final byte[] user;
    private final byte[] owner;
    private final byte[] userKey;
    private final byte[] ownerKey;
    private final byte[] encryptedPermissions;

    PdfPassword(char[] password) throws IOException {
        byte[] value = Normalizer.normalize(new String(password), Normalizer.Form.NFKC).getBytes(StandardCharsets.UTF_8);
        if (value.length == 0 || value.length > 127) throw new IOException("Invalid PDF password length");
        byte[] ownerPassword = random(32);
        try {
            byte[] uValidation = random(8), uKeySalt = random(8), oValidation = random(8), oKeySalt = random(8);
            user = concat(hash(value, uValidation, new byte[0]), uValidation, uKeySalt);
            userKey = aes(Cipher.ENCRYPT_MODE, hash(value, uKeySalt, new byte[0]), ZERO_IV, false).doFinal(fileKey);
            owner = concat(hash(ownerPassword, oValidation, user), oValidation, oKeySalt);
            ownerKey = aes(Cipher.ENCRYPT_MODE, hash(ownerPassword, oKeySalt, user), ZERO_IV, false).doFinal(fileKey);
            byte[] permissions = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(PERMISSIONS).putInt(-1)
                    .put(new byte[]{'T', 'a', 'd', 'b'}).put(random(4)).array();
            Cipher ecb = Cipher.getInstance("AES/ECB/NoPadding");
            ecb.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(fileKey, "AES"));
            encryptedPermissions = ecb.doFinal(permissions);
        } catch (GeneralSecurityException failure) {
            throw new IOException("Cannot protect PDF", failure);
        } finally { Arrays.fill(value, (byte) 0); Arrays.fill(ownerPassword, (byte) 0); }
    }

    String dictionary() {
        return "<< /Filter /Standard /V 5 /R 6 /Length 256 /P " + PERMISSIONS + " /EncryptMetadata true"
                + " /O <" + hex(owner) + "> /U <" + hex(user) + "> /OE <" + hex(ownerKey) + "> /UE <" + hex(userKey)
                + "> /Perms <" + hex(encryptedPermissions) + "> /CF << /StdCF << /Type /CryptFilter /CFM /AESV3"
                + " /AuthEvent /DocOpen /Length 32 >> >> /StmF /StdCF /StrF /StdCF >>";
    }

    String trailer(int encryptObject) {
        return " /Encrypt " + encryptObject + " 0 R /ID [<" + hex(fileId) + "><" + hex(fileId) + ">]";
    }

    byte[] newIv() { return random(16); }
    long encryptedLength(long original) { return 16 + 16 * (original / 16 + 1); }

    Cipher stream(byte[] iv) throws IOException {
        try { return aes(Cipher.ENCRYPT_MODE, fileKey, iv, true); }
        catch (GeneralSecurityException failure) { throw new IOException("Cannot encrypt PDF stream", failure); }
    }

    private static byte[] hash(byte[] password, byte[] salt, byte[] ownerData) throws GeneralSecurityException {
        byte[] key = digest("SHA-256", concat(password, salt, ownerData));
        int round = 0, tail;
        do {
            byte[] word = concat(password, key, ownerData);
            byte[] buffer = new byte[word.length * 64];
            for (int i = 0; i < 64; i++) System.arraycopy(word, 0, buffer, word.length * i, word.length);
            Cipher step = aes(Cipher.ENCRYPT_MODE, Arrays.copyOf(key, 16), Arrays.copyOfRange(key, 16, 32), false);
            byte[] encrypted = step.doFinal(buffer);
            int sum = 0;
            for (int i = 0; i < 16; i++) sum += encrypted[i] & 255;
            String algorithm = switch (sum % 3) { case 0 -> "SHA-256"; case 1 -> "SHA-384"; default -> "SHA-512"; };
            key = digest(algorithm, encrypted);
            tail = encrypted[encrypted.length - 1] & 255;
            round++;
            Arrays.fill(word, (byte) 0);
            Arrays.fill(buffer, (byte) 0);
        } while (round < 64 || tail > round - 32);
        return Arrays.copyOf(key, 32);
    }

    private static Cipher aes(int mode, byte[] key, byte[] iv, boolean padded) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(padded ? "AES/CBC/PKCS5Padding" : "AES/CBC/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher;
    }

    private static byte[] digest(String algorithm, byte[] bytes) throws GeneralSecurityException {
        return MessageDigest.getInstance(algorithm).digest(bytes);
    }

    private byte[] random(int count) { byte[] bytes = new byte[count]; random.nextBytes(bytes); return bytes; }

    private static byte[] concat(byte[] a, byte[] b, byte[] c) {
        return ByteBuffer.allocate(a.length + b.length + c.length).put(a).put(b).put(c).array();
    }

    private static String hex(byte[] value) {
        char[] digits = "0123456789ABCDEF".toCharArray();
        char[] output = new char[value.length * 2];
        for (int i = 0; i < value.length; i++) {
            output[2 * i] = digits[(value[i] & 255) >>> 4];
            output[2 * i + 1] = digits[value[i] & 15];
        }
        return new String(output);
    }
}
