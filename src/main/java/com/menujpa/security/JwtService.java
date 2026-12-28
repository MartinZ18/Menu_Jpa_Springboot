package com.menujpa.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Date;

@Service
public class JwtService {

    // Claim con la huella de la contrasenia vigente al emitir el token (ver huellaDeCredencial).
    static final String CLAIM_CREDENCIAL = "cred";

    private final SecretKey key;
    private final long expirationMs;

    public JwtService(@Value("${jwt.secret}") String secret,
                       @Value("${jwt.expiration-ms:86400000}") long expirationMs) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expirationMs = expirationMs;
    }

    public String generarToken(String usuario, String rol) {
        return generarToken(usuario, rol, null);
    }

    // Token atado a la contrasenia actual: si la contrasenia cambia, la huella deja de coincidir y
    // el JwtAuthenticationFilter rechaza los tokens emitidos antes del cambio. Un token sin huella
    // (el de dos argumentos) nunca autentica.
    public String generarToken(String usuario, String rol, String contraseniaHasheada) {
        Date ahora = new Date();
        Date expiracion = new Date(ahora.getTime() + expirationMs);
        var builder = Jwts.builder()
            .subject(usuario)
            .claim("rol", rol)
            .issuedAt(ahora)
            .expiration(expiracion);
        if (contraseniaHasheada != null) {
            builder.claim(CLAIM_CREDENCIAL, huellaDeCredencial(contraseniaHasheada));
        }
        return builder.signWith(key).compact();
    }

    public Claims parseToken(String token) {
        return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
    }

    public boolean esValido(String token) {
        try {
            parseToken(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    // true solo si el token trae huella y coincide con la contrasenia guardada hoy.
    public boolean credencialVigente(Claims claims, String contraseniaHasheadaActual) {
        String huella = claims.get(CLAIM_CREDENCIAL, String.class);
        if (huella == null || contraseniaHasheadaActual == null) return false;
        return MessageDigest.isEqual(
            huella.getBytes(StandardCharsets.UTF_8),
            huellaDeCredencial(contraseniaHasheadaActual).getBytes(StandardCharsets.UTF_8));
    }

    // HMAC del hash BCrypt con la clave del JWT: el payload del token es legible por cualquiera, asi
    // que no se pone el hash ni algo derivable de el sin la clave.
    private String huellaDeCredencial(String contraseniaHasheada) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getEncoded(), "HmacSHA256"));
            byte[] firma = mac.doFinal(contraseniaHasheada.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(firma).substring(0, 22);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 no disponible", e);
        }
    }
}
