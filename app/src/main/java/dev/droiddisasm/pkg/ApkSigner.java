package dev.droiddisasm.pkg;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAKey;
import java.util.Date;

import javax.security.auth.x500.X500Principal;

/**
 * Signs a rebuilt APK with APK Signature Scheme v2.
 *
 * <p>The package is read from disk in chunks and written to the caller's
 * stream, so a large archive never has to exist twice in memory. The signing
 * key is generated once into the Android keystore and reused for every export,
 * so successive builds share one identity. Only v2 is emitted: the app
 * requires Android 8.0, where v2 is supported.
 */
public final class ApkSigner {

    private static final String KEY_STORE = "AndroidKeyStore";
    private static final String ALIAS = "droiddisasm-apk-signing";
    private static final int V2_BLOCK_ID = 0x7109871a;
    private static final int SIG_RSA_PKCS1_SHA256 = 0x0103;
    private static final int CHUNK = 1 << 20;
    private static final byte[] MAGIC =
            "APK Sig Block 42".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    private static final int COPY = 1 << 16;

    private ApkSigner() {
    }

    /** Inserts a v2 signing block and writes the signed package. */
    public static long sign(File input, OutputStream target) throws Exception {
        KeyStore.PrivateKeyEntry key = loadKey();
        X509Certificate certificate = (X509Certificate) key.getCertificate();
        PrivateKey privateKey = key.getPrivateKey();

        try (RandomAccessFile source = new RandomAccessFile(input, "r")) {
            long length = source.length();
            if (length < 22) throw new IOException("file is too short for a ZIP");
            int eocd = findEndRecord(source, length);
            int directorySize = readInt(source, eocd + 12);
            int directoryOffset = readInt(source, eocd + 16);
            if (directoryOffset + directorySize != eocd) {
                throw new IOException("central directory does not end at EOCD");
            }

            int signatureSize = ((RSAKey) certificate.getPublicKey())
                    .getModulus().bitLength() / 8;
            byte[] publicKey = certificate.getPublicKey().getEncoded();
            byte[] certificateBytes = certificate.getEncoded();

            int tailLength = (int) (length - eocd);
            byte[] eocdTail = new byte[tailLength];
            source.seek(eocd);
            source.readFully(eocdTail);

            long chunkCountLong = chunksOf(directoryOffset)
                    + chunksOf(directorySize) + chunksOf(tailLength);
            if (chunkCountLong > Integer.MAX_VALUE) {
                throw new IOException("package is too large to sign");
            }
            int chunkCount = (int) chunkCountLong;

            int signedDataSize = 60 + certificateBytes.length;
            int signatureRecord = 12 + signatureSize;
            int valueSize = 20 + signedDataSize + signatureRecord
                    + publicKey.length;
            long blockSizeField = 8 + 4 + valueSize + 8 + 16;
            long blockTotal = 8 + blockSizeField;

            byte[] outputEnd = eocdTail.clone();
            writeInt(outputEnd, 16, (int) (directoryOffset + blockTotal));
            byte[] digestEnd = eocdTail.clone();
            writeInt(digestEnd, 16, (int) directoryOffset);

            ContentDigest digester = new ContentDigest(chunkCount);
            byte[] copy = new byte[COPY];
            long remaining = directoryOffset;
            source.seek(0);
            while (remaining > 0) {
                int count = (int) Math.min(COPY, remaining);
                source.readFully(copy, 0, count);
                digester.update(copy, count);
                remaining -= count;
            }
            digester.endSection();
            remaining = directorySize;
            while (remaining > 0) {
                int count = (int) Math.min(COPY, remaining);
                source.readFully(copy, 0, count);
                digester.update(copy, count);
                remaining -= count;
            }
            digester.endSection();
            digester.update(digestEnd, digestEnd.length);
            byte[] contentDigest = digester.finish();

            ByteArrayOutputStream signedData = new ByteArrayOutputStream(signedDataSize);
            writeInt(signedData, 44);
            writeInt(signedData, 40);
            writeInt(signedData, SIG_RSA_PKCS1_SHA256);
            writeInt(signedData, contentDigest.length);
            signedData.write(contentDigest);
            writeInt(signedData, 4 + certificateBytes.length);
            writeInt(signedData, certificateBytes.length);
            signedData.write(certificateBytes);
            writeInt(signedData, 0);
            byte[] signed = signedData.toByteArray();
            if (signed.length != signedDataSize) {
                throw new IOException("signed data size mismatch");
            }

            Signature rsa = Signature.getInstance("SHA256withRSA");
            rsa.initSign(privateKey);
            rsa.update(signed);
            byte[] signature = rsa.sign();
            if (signature.length != signatureSize) {
                throw new IOException("unexpected signature size");
            }

            ByteArrayOutputStream signer = new ByteArrayOutputStream(valueSize);
            writeInt(signer, signedDataSize);
            signer.write(signed);
            writeInt(signer, signatureRecord);
            writeInt(signer, 8 + signature.length);
            writeInt(signer, SIG_RSA_PKCS1_SHA256);
            writeInt(signer, signature.length);
            signer.write(signature);
            writeInt(signer, publicKey.length);
            signer.write(publicKey);
            byte[] signerBytes = signer.toByteArray();
            if (signerBytes.length != 12 + signedDataSize + signatureRecord
                    + publicKey.length) {
                throw new IOException("signer size mismatch");
            }

            ByteArrayOutputStream value = new ByteArrayOutputStream(
                    8 + signerBytes.length);
            writeInt(value, 4 + signerBytes.length);
            writeInt(value, signerBytes.length);
            value.write(signerBytes);
            byte[] v2Value = value.toByteArray();
            if (v2Value.length != valueSize) {
                throw new IOException("v2 block size mismatch");
            }

            ByteArrayOutputStream block = new ByteArrayOutputStream((int) blockTotal);
            writeLong(block, blockSizeField);
            writeLong(block, 4 + v2Value.length);
            writeInt(block, V2_BLOCK_ID);
            block.write(v2Value);
            writeLong(block, blockSizeField);
            block.write(MAGIC);
            byte[] signingBlock = block.toByteArray();
            if (signingBlock.length != blockTotal) {
                throw new IOException("signing block size mismatch");
            }

            long written = 0;
            remaining = directoryOffset;
            source.seek(0);
            while (remaining > 0) {
                int count = (int) Math.min(COPY, remaining);
                source.readFully(copy, 0, count);
                target.write(copy, 0, count);
                written += count;
                remaining -= count;
            }
            target.write(signingBlock);
            written += signingBlock.length;

            remaining = directorySize;
            while (remaining > 0) {
                int count = (int) Math.min(COPY, remaining);
                source.readFully(copy, 0, count);
                target.write(copy, 0, count);
                written += count;
                remaining -= count;
            }
            target.write(outputEnd);
            written += outputEnd.length;
            target.flush();
            return written;
        }
    }

    /**
     * Builds the v2 content digest: one digest per 1 MiB chunk, then a digest
     * over the chunk count and all chunk digests.
     */
    private static final class ContentDigest {
        private final MessageDigest chunkHash;
        private final MessageDigest totalHash;
        private final byte[] chunk = new byte[CHUNK];
        private final byte[] prefix = new byte[5];
        private int filled;

        ContentDigest(int chunkCount) throws Exception {
            chunkHash = MessageDigest.getInstance("SHA-256");
            totalHash = MessageDigest.getInstance("SHA-256");
            totalHash.update((byte) 0x5a);
            totalHash.update(littleEndian(chunkCount));
        }

        void update(byte[] data, int length) {
            int offset = 0;
            while (length > 0) {
                int take = Math.min(length, CHUNK - filled);
                System.arraycopy(data, offset, chunk, filled, take);
                filled += take;
                offset += take;
                length -= take;
                if (filled == CHUNK) flush();
            }
        }

        byte[] finish() {
            if (filled > 0) flush();
            return totalHash.digest();
        }

        /** Chunking restarts at each section boundary, per the v2 layout. */
        void endSection() {
            if (filled > 0) flush();
        }

        private void flush() {
            prefix[0] = (byte) 0xa5;
            byte[] size = littleEndian(filled);
            System.arraycopy(size, 0, prefix, 1, 4);
            chunkHash.update(prefix);
            chunkHash.update(chunk, 0, filled);
            totalHash.update(chunkHash.digest());
            filled = 0;
        }
    }

    private static long chunksOf(long length) {
        return length <= 0 ? 0 : (length + CHUNK - 1) / CHUNK;
    }

    private static byte[] littleEndian(int value) {
        byte[] bytes = new byte[4];
        bytes[0] = (byte) value;
        bytes[1] = (byte) (value >>> 8);
        bytes[2] = (byte) (value >>> 16);
        bytes[3] = (byte) (value >>> 24);
        return bytes;
    }

    private static KeyStore.PrivateKeyEntry loadKey() throws Exception {
        KeyStore store = KeyStore.getInstance(KEY_STORE);
        store.load(null);
        try {
            KeyStore.Entry entry = store.getEntry(ALIAS, null);
            if (entry instanceof KeyStore.PrivateKeyEntry) {
                return (KeyStore.PrivateKeyEntry) entry;
            }
        } catch (Exception invalidated) {
            store.deleteEntry(ALIAS);
        }

        KeyPairGenerator generator = KeyPairGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_RSA, KEY_STORE);
        Date now = new Date();
        generator.initialize(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_SIGN)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .setCertificateSubject(new X500Principal("CN=DroidDisasm"))
                .setCertificateSerialNumber(
                        BigInteger.valueOf(System.currentTimeMillis()))
                .setCertificateNotBefore(new Date(now.getTime() - 86400000L))
                .setCertificateNotAfter(new Date(now.getTime()
                        + 25L * 365 * 86400000L))
                .build());
        KeyPair pair = generator.generateKeyPair();
        if (pair.getPrivate() == null) throw new IOException("no signing key");

        store.load(null);
        KeyStore.Entry created = store.getEntry(ALIAS, null);
        if (created instanceof KeyStore.PrivateKeyEntry) {
            return (KeyStore.PrivateKeyEntry) created;
        }
        throw new IOException("signing key was not created");
    }

    private static int findEndRecord(RandomAccessFile file, long length)
            throws IOException {
        int tail = (int) Math.min(length, 22 + 0xFFFF);
        byte[] data = new byte[tail];
        file.seek(length - tail);
        file.readFully(data);
        for (int at = tail - 22; at >= 0; at--) {
            if (readInt(data, at) != 0x06054b50) continue;
            int comment = readShort(data, at + 20);
            if (at + 22 + comment <= data.length) {
                return (int) (length - tail + at);
            }
        }
        throw new IOException("no ZIP end record");
    }

    private static int readShort(byte[] data, int at) throws IOException {
        if (at < 0 || at + 2 > data.length) throw new IOException("truncated");
        return (data[at] & 0xff) | ((data[at + 1] & 0xff) << 8);
    }

    private static int readInt(byte[] data, int at) throws IOException {
        if (at < 0 || at + 4 > data.length) throw new IOException("truncated");
        return (data[at] & 0xff) | ((data[at + 1] & 0xff) << 8)
                | ((data[at + 2] & 0xff) << 16) | ((data[at + 3] & 0xff) << 24);
    }

    private static int readInt(RandomAccessFile file, long at) throws IOException {
        file.seek(at);
        int b0 = file.read();
        int b1 = file.read();
        int b2 = file.read();
        int b3 = file.read();
        if ((b0 | b1 | b2 | b3) < 0) throw new IOException("truncated");
        return b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
    }

    private static void writeInt(ByteArrayOutputStream out, int value) {
        out.write(value);
        out.write(value >>> 8);
        out.write(value >>> 16);
        out.write(value >>> 24);
    }

    private static void writeLong(ByteArrayOutputStream out, long value) {
        for (int shift = 0; shift < 64; shift += 8) {
            out.write((int) (value >>> shift));
        }
    }

    private static void writeInt(byte[] data, int at, int value) {
        data[at] = (byte) value;
        data[at + 1] = (byte) (value >>> 8);
        data[at + 2] = (byte) (value >>> 16);
        data[at + 3] = (byte) (value >>> 24);
    }
}
