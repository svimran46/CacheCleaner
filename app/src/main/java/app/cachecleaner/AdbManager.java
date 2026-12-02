package app.cachecleaner;

import android.content.Context;
import android.os.Build;
import android.sun.misc.BASE64Encoder;
import android.sun.security.provider.X509Factory;
import android.sun.security.x509.AlgorithmId;
import android.sun.security.x509.CertificateAlgorithmId;
import android.sun.security.x509.CertificateExtensions;
import android.sun.security.x509.CertificateIssuerName;
import android.sun.security.x509.CertificateSerialNumber;
import android.sun.security.x509.CertificateSubjectName;
import android.sun.security.x509.CertificateValidity;
import android.sun.security.x509.CertificateVersion;
import android.sun.security.x509.CertificateX509Key;
import android.sun.security.x509.KeyIdentifier;
import android.sun.security.x509.SubjectKeyIdentifierExtension;
import android.sun.security.x509.X500Name;
import android.sun.security.x509.X509CertImpl;
import android.sun.security.x509.X509CertInfo;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.spec.EncodedKeySpec;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;
import java.util.Random;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;

/**
 * ADB identity for this install.
 *
 * adbd (the wireless-debugging daemon) authenticates a client by its RSA key. The key is generated
 * once, kept in the app's private storage, and registered with adbd by the one-time pairing step.
 * Pairing therefore survives reboots; only a reinstall throws the identity away.
 */
final class AdbManager extends AbsAdbConnectionManager {

    static final String KEY_FILE = "adb_key.pk8";
    static final String CERT_FILE = "adb_cert.pem";

    private static AdbManager instance;

    static synchronized AdbManager get(Context context) throws Exception {
        if (instance == null) {
            instance = new AdbManager(context.getApplicationContext());
        }
        return instance;
    }

    private final PrivateKey privateKey;
    private final Certificate certificate;

    private AdbManager(Context context) throws Exception {
        setApi(Build.VERSION.SDK_INT);

        PrivateKey key = readKey(context);
        Certificate cert = readCert(context);
        if (key == null || cert == null) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048, SecureRandom.getInstance("SHA1PRNG"));
            KeyPair pair = generator.generateKeyPair();
            key = pair.getPrivate();
            cert = selfSigned(pair);
            writeKey(context, key);
            writeCert(context, cert);
        }
        privateKey = key;
        certificate = cert;
    }

    @Override
    protected PrivateKey getPrivateKey() {
        return privateKey;
    }

    @Override
    protected Certificate getCertificate() {
        return certificate;
    }

    @Override
    protected String getDeviceName() {
        return "CacheCleaner";
    }

    // ------------------------------------------------------------- cert

    private static Certificate selfSigned(KeyPair pair) throws Exception {
        PublicKey publicKey = pair.getPublic();
        String subject = "CN=Cache Cleaner";
        String algorithm = "SHA512withRSA";

        Date notBefore = new Date();
        Date notAfter = new Date(System.currentTimeMillis() + 10L * 365L * 24L * 3600L * 1000L);

        CertificateExtensions extensions = new CertificateExtensions();
        extensions.set("SubjectKeyIdentifier", new SubjectKeyIdentifierExtension(
                new KeyIdentifier(publicKey).getIdentifier()));

        X500Name name = new X500Name(subject);
        CertificateValidity validity = new CertificateValidity(notBefore, notAfter);

        X509CertInfo info = new X509CertInfo();
        info.set("version", new CertificateVersion(2));
        info.set("serialNumber",
                new CertificateSerialNumber(new Random().nextInt() & Integer.MAX_VALUE));
        info.set("algorithmID", new CertificateAlgorithmId(AlgorithmId.get(algorithm)));
        info.set("subject", new CertificateSubjectName(name));
        info.set("key", new CertificateX509Key(publicKey));
        info.set("validity", validity);
        info.set("issuer", new CertificateIssuerName(name));
        info.set("extensions", extensions);

        X509CertImpl impl = new X509CertImpl(info);
        impl.sign(pair.getPrivate(), algorithm);
        return impl;
    }

    // ---------------------------------------------------------- storage

    private static PrivateKey readKey(Context context)
            throws IOException, NoSuchAlgorithmException, InvalidKeySpecException {
        File file = new File(context.getFilesDir(), KEY_FILE);
        if (!file.exists()) {
            return null;
        }
        byte[] bytes = new byte[(int) file.length()];
        try (InputStream in = new FileInputStream(file)) {
            int read = 0;
            while (read < bytes.length) {
                int n = in.read(bytes, read, bytes.length - read);
                if (n < 0) {
                    break;
                }
                read += n;
            }
        }
        EncodedKeySpec spec = new PKCS8EncodedKeySpec(bytes);
        return KeyFactory.getInstance("RSA").generatePrivate(spec);
    }

    private static void writeKey(Context context, PrivateKey key) throws IOException {
        try (OutputStream out = new FileOutputStream(new File(context.getFilesDir(), KEY_FILE))) {
            out.write(key.getEncoded());
        }
    }

    private static Certificate readCert(Context context)
            throws IOException, CertificateException {
        File file = new File(context.getFilesDir(), CERT_FILE);
        if (!file.exists()) {
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            return CertificateFactory.getInstance("X.509").generateCertificate(in);
        }
    }

    private static void writeCert(Context context, Certificate certificate)
            throws CertificateEncodingException, IOException {
        try (OutputStream out = new FileOutputStream(new File(context.getFilesDir(), CERT_FILE))) {
            out.write(X509Factory.BEGIN_CERT.getBytes(StandardCharsets.UTF_8));
            out.write('\n');
            new BASE64Encoder().encode(certificate.getEncoded(), out);
            out.write('\n');
            out.write(X509Factory.END_CERT.getBytes(StandardCharsets.UTF_8));
        }
    }
}
