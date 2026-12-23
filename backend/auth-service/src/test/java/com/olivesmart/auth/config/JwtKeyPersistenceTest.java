package com.olivesmart.auth.config;

import com.nimbusds.jose.jwk.RSAKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class JwtKeyPersistenceTest {

    @Test
    void signingKeyLoadedFromSameKeystoreAcrossRestartsHasIdenticalModulusAndKid(@TempDir Path tempDir) throws Exception {
        Path keystoreFile = tempDir.resolve("test-signing.p12");
        String password = "TestKeystorePassword123!";
        String alias = "olivesmart-test-jwt";

        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        Process proc = new ProcessBuilder(
                keytool, "-genkeypair",
                "-alias", alias,
                "-keyalg", "RSA",
                "-keysize", "2048",
                "-sigalg", "SHA256withRSA",
                "-storetype", "PKCS12",
                "-keystore", keystoreFile.toString(),
                "-storepass", password,
                "-keypass", password,
                "-validity", "365",
                "-dname", "CN=test-auth, O=OliveSmart"
        ).redirectErrorStream(true).start();
        int exit = proc.waitFor();
        assertThat(exit).isZero();

        AuthProperties props = new AuthProperties(
                "http://127.0.0.1:8083", "olivesmart-api", "olivesmart-internal",
                null, null, null,
                new AuthProperties.Keystore(keystoreFile.toString(), password, alias, password),
                null, null, null, null
        );

        JwtKeystoreConfig config1 = new JwtKeystoreConfig();
        JwtKeystoreConfig config2 = new JwtKeystoreConfig();

        RSAKey keyFirstStart = config1.signingRsaKey(props);
        RSAKey keySecondStart = config2.signingRsaKey(props);

        assertThat(keyFirstStart.getKeyID()).isNotBlank().isEqualTo(keySecondStart.getKeyID());
        assertThat(keyFirstStart.toRSAPublicKey().getModulus())
                .isEqualTo(keySecondStart.toRSAPublicKey().getModulus());
        assertThat(keyFirstStart.toRSAPublicKey().getPublicExponent())
                .isEqualTo(keySecondStart.toRSAPublicKey().getPublicExponent());
    }
}
