package iq.mustamsakati.rebuild;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

final class BackupCipher {
    private static final byte[] MAGIC = {'M', 'S', 'K', 'T', 'B', 'K', 1, 0};
    private static final int SIZE = 64 * 1024;
    private static final int TAG_BYTES = 16;
    private static final int HEADER_BYTES = MAGIC.length + 16 + 8;

    private BackupCipher() {}

    static boolean hasHeader(byte[] prefix) { return java.util.Arrays.equals(MAGIC, prefix); }

    static OutputStream encrypt(OutputStream output, char[] password) throws IOException {
        byte[] header = new byte[HEADER_BYTES];
        new SecureRandom().nextBytes(header);
        System.arraycopy(MAGIC, 0, header, 0, MAGIC.length);
        DataOutputStream destination = new DataOutputStream(output);
        SecretKeySpec key = secret(password, header);
        destination.write(header);
        return new OutputStream() {
            final byte[] buffer = new byte[SIZE];
            int length;
            int sequence;
            boolean closed;

            @Override public void write(int value) throws IOException {
                if (closed) throw new IOException("Backup output closed");
                buffer[length++] = (byte) value;
                if (length == SIZE) flushChunk();
            }

            @Override public void write(byte[] bytes, int offset, int count) throws IOException {
                if (closed) throw new IOException("Backup output closed");
                for (int remaining = count; remaining > 0; ) {
                    int copy = Math.min(remaining, SIZE - length);
                    System.arraycopy(bytes, offset, buffer, length, copy);
                    offset += copy;
                    length += copy;
                    remaining -= copy;
                    if (length == SIZE) flushChunk();
                }
            }

            private void flushChunk() throws IOException {
                byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, key, header, sequence++, length, buffer, length);
                destination.writeInt(length);
                destination.write(encrypted);
                length = 0;
            }

            @Override public void close() throws IOException {
                if (closed) return;
                try {
                    if (length > 0) flushChunk();
                    flushChunk();
                    destination.flush();
                } finally {
                    closed = true;
                    Arrays.fill(buffer, (byte) 0);
                    destination.close();
                }
            }
        };
    }

    static InputStream decrypt(InputStream input, char[] password) throws IOException {
        DataInputStream source = new DataInputStream(input);
        byte[] header = new byte[HEADER_BYTES];
        source.readFully(header);
        if (!Arrays.equals(MAGIC, Arrays.copyOf(header, MAGIC.length))) throw new IOException("Unknown backup format");
        SecretKeySpec key = secret(password, header);
        return new InputStream() {
            byte[] block = new byte[0];
            int offset;
            int sequence;
            boolean ended;

            private boolean next() throws IOException {
                if (offset < block.length) return true;
                if (ended) return false;
                int length = source.readInt();
                if (length < 0 || length > SIZE) throw new IOException("Invalid backup chunk length");
                byte[] encrypted = new byte[length + TAG_BYTES];
                source.readFully(encrypted);
                block = cipher(Cipher.DECRYPT_MODE, key, header, sequence++, length, encrypted, encrypted.length);
                offset = 0;
                if (length > 0) return true;
                if (source.read() != -1) throw new IOException("Trailing backup data");
                ended = true;
                return false;
            }

            @Override public int read() throws IOException { return next() ? block[offset++] & 255 : -1; }

            @Override public int read(byte[] buffer, int start, int count) throws IOException {
                if (count == 0) return 0;
                if (!next()) return -1;
                int length = Math.min(count, block.length - offset);
                System.arraycopy(block, offset, buffer, start, length);
                offset += length;
                return length;
            }

            @Override public void close() throws IOException { source.close(); }
        };
    }

    private static SecretKeySpec secret(char[] password, byte[] header) throws IOException {
        PBEKeySpec specs = new PBEKeySpec(password, Arrays.copyOfRange(header, MAGIC.length, MAGIC.length + 16),
                310_000, 256);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(specs).getEncoded();
            try { return new SecretKeySpec(key, "AES"); }
            finally { Arrays.fill(key, (byte) 0); }
        } catch (GeneralSecurityException failure) {
            throw new IOException("Cannot derive backup key", failure);
        } finally { specs.clearPassword(); }
    }

    private static byte[] cipher(int mode, SecretKeySpec key, byte[] header, int sequence,
                                 int length, byte[] bytes, int count) throws IOException {
        if (sequence < 0) throw new IOException("Backup exceeds sequence range");
        byte[] iv = ByteBuffer.allocate(12).put(header, MAGIC.length + 16, 8).putInt(sequence).array();
        byte[] record = ByteBuffer.allocate(8).putInt(sequence).putInt(length).array();
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, iv));
            cipher.updateAAD(header);
            cipher.updateAAD(record);
            return cipher.doFinal(bytes, 0, count);
        } catch (GeneralSecurityException failure) {
            throw new IOException("Wrong backup password or damaged backup", failure);
        }
    }
}
