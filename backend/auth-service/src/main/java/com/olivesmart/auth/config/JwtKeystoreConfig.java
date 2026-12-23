package com.olivesmart.auth.config;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.io.InputStream;
import java.security.Key;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.security.UnrecoverableKeyException;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

/**
 * Loads the persistent RSA signing keypair from a local PKCS12 keystore so JWT signatures
 * and JWKS key IDs remain stable across application restarts.
 */
@Configuration
public class JwtKeystoreConfig {

    @Bean
    public RSAKey signingRsaKey(AuthProperties properties) {
        AuthProperties.Keystore ks = properties.keystore();
        if (ks == null || ks.path() == null || ks.path().isBlank()) {
            throw new IllegalStateException("olivesmart.auth.keystore.path must be configured");
        }
        if (ks.password() == null || ks.password().isBlank()) {
            throw new IllegalStateException("olivesmart.auth.keystore.password must be configured");
        }
        String alias = (ks.alias() == null || ks.alias().isBlank()) ? "olivesmart-auth-jwt" : ks.alias();
        char[] storePassword = ks.password().toCharArray();
        char[] keyPassword = (ks.keyPassword() == null || ks.keyPassword().isBlank())
                ? storePassword
                : ks.keyPassword().toCharArray();

        Resource resource = resolveKeystoreResource(ks.path());
        if (!resource.exists()) {
            throw new IllegalStateException(
                    "JWT signing keystore not found at '" + ks.path()
                            + "'. Run infrastructure/scripts/generate-auth-keystore.ps1 first.");
        }

        try (InputStream in = resource.getInputStream()) {
            KeyStore keyStore = KeyStore.getInstance("PKCS12");
            keyStore.load(in, storePassword);

            Key key = keyStore.getKey(alias, keyPassword);
            if (!(key instanceof RSAPrivateKey privateKey)) {
                throw new IllegalStateException("Keystore alias '" + alias + "' does not hold an RSA private key");
            }
            Certificate cert = keyStore.getCertificate(alias);
            if (cert == null || !(cert.getPublicKey() instanceof RSAPublicKey publicKey)) {
                throw new IllegalStateException("Keystore alias '" + alias + "' does not hold an RSA public certificate");
            }

            RSAKey base = new RSAKey.Builder(publicKey)
                    .privateKey(privateKey)
                    .keyUse(KeyUse.SIGNATURE)
                    .build();
            String deterministicKid = base.computeThumbprint().toString();
            return new RSAKey.Builder(publicKey)
                    .privateKey(privateKey)
                    .keyUse(KeyUse.SIGNATURE)
                    .keyID(deterministicKid)
                    .build();
        } catch (IOException | KeyStoreException | CertificateException | NoSuchAlgorithmException
                 | UnrecoverableKeyException | JOSEException ex) {
            throw new IllegalStateException("Failed to load persistent RSA signing key from keystore", ex);
        }
    }

    @Bean
    public JWKSource<SecurityContext> jwkSource(RSAKey signingRsaKey) {
        return new ImmutableJWKSet<>(new JWKSet(signingRsaKey));
    }

    private static Resource resolveKeystoreResource(String path) {
        if (path.startsWith("classpath:")) {
            return new ClassPathResource(path.substring("classpath:".length()));
        }
        return new FileSystemResource(path);
    }
}
