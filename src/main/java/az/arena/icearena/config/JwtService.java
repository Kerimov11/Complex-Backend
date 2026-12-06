// File: src/main/java/az/arena/icearena/config/JwtService.java
package az.arena.icearena.config;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.Function;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

@Service
public class JwtService {

    /** HS256 üçün minimum 256 bit (32 bayt) açar tələb olunur. */
    private static final int MIN_SECRET_BYTES = 32;
    private static final String PASSWORD_VERSION_CLAIM = "pv";

    /** Açar kodda və ya repoda saxlanmır — JWT_SECRET mühit dəyişəni (jwt.secret) ilə verilir. */
    @Value("${jwt.secret:}")
    private String secretKey;

    @Value("${jwt.expiration:86400000}")
    private long jwtExpiration;

    private SecretKey signInKey;

    @PostConstruct
    void initSigningKey() {
        if (secretKey == null || secretKey.isBlank()) {
            throw new IllegalStateException(
                    "JWT açarı təyin edilməyib. JWT_SECRET mühit dəyişənini (ən azı "
                            + MIN_SECRET_BYTES + " simvol, təsadüfi) verin. "
                            + "Lokal inkişaf üçün SPRING_PROFILES_ACTIVE=dev istifadə edin.");
        }
        byte[] keyBytes = secretKey.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "JWT_SECRET çox qısadır: ən azı " + MIN_SECRET_BYTES + " simvol olmalıdır.");
        }
        this.signInKey = Keys.hmacShaKeyFor(keyBytes);
    }

    public String extractUsername(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = extractAllClaims(token);
        return claimsResolver.apply(claims);
    }

    public String generateToken(UserDetails userDetails) {
        return generateToken(new HashMap<>(), userDetails);
    }

    public String generateToken(Map<String, Object> extraClaims, UserDetails userDetails) {
        // "pv" (password version): parol dəyişəndə (bərpa, profil, admin) köhnə tokenlər avtomatik etibarsız olur.
        Map<String, Object> claims = new HashMap<>(extraClaims);
        claims.put(PASSWORD_VERSION_CLAIM, passwordVersion(userDetails));
        return buildToken(claims, userDetails, jwtExpiration);
    }

    private String buildToken(Map<String, Object> extraClaims, UserDetails userDetails, long expiration) {
        return Jwts.builder()
                .claims(extraClaims)
                .subject(userDetails.getUsername())
                .issuedAt(new Date(System.currentTimeMillis()))
                .expiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(getSignInKey())
                .compact();
    }

    public boolean isTokenValid(String token, UserDetails userDetails) {
        final Claims claims = extractAllClaims(token);
        final String username = claims.getSubject();
        final String tokenVersion = claims.get(PASSWORD_VERSION_CLAIM, String.class);
        return username != null
                && username.equals(userDetails.getUsername())
                && claims.getExpiration() != null
                && !claims.getExpiration().before(new Date())
                && passwordVersion(userDetails).equals(tokenVersion);
    }

    /** Parol hash-inin qısa SHA-256 izi: parol dəyişəndə dəyişir, hash-in özünü token-də açıqlamır. */
    private static String passwordVersion(UserDetails userDetails) {
        String password = userDetails.getPassword() == null ? "" : userDetails.getPassword();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(password.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 mövcud deyil", ex);
        }
    }

    private boolean isTokenExpired(String token) {
        return extractExpiration(token).before(new Date());
    }

    private Date extractExpiration(String token) {
        return extractClaim(token, Claims::getExpiration);
    }

    private Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(getSignInKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    private SecretKey getSignInKey() {
        return signInKey;
    }
}
