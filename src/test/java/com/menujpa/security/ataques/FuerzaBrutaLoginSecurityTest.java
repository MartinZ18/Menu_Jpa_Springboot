package com.menujpa.security.ataques;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

// Fuerza bruta contra /api/v1/auth/login y el RateLimitFilter (5 intentos / 60 s por IP).
// Todas las peticiones salen de 127.0.0.1, asi que cada test necesita un RateLimitFilter limpio:
// contexto propio (propiedad extra = clave de cache distinta) y descartado despues de cada test.
@TestPropertySource(properties = "spring.application.name=ataque-fuerza-bruta")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class FuerzaBrutaLoginSecurityTest extends AtaqueHttpBase {

    private static final String CLAVE_CORRECTA = "ClaveCorrecta#2026";

    @BeforeEach
    void victimaExiste() {
        doReturn(User.withUsername("victima")
                .password(new BCryptPasswordEncoder().encode(CLAVE_CORRECTA))
                .roles("CLIENTE").build())
            .when(usuarios).loadUserByUsername("victima");
    }

    // Formas en que la defensa podria fallar:
    // - el filtro compara request.getRequestURI() (URI CRUDA, sin decodificar) contra un Set exacto,
    //   mientras Spring Security y Spring MVC matchean la ruta DECODIFICADA: "/api/v1/auth/%6cogin"
    //   no esta en el Set (sin limite) pero llega igual al AuthController (permitAll + @PostMapping);
    // - StrictHttpFirewall no rechaza letras codificadas (solo %2F, %2E, %25, %3B, %5C...).
    // Si la defensa funciona, tras agotar el cupo TODA variante de la ruta responde 429 y la
    // contraseña nunca se vuelve a comprobar.
    @Test
    void login_rutaConLetrasCodificadas_noEsquivaElRateLimit() throws Exception {
        String malo = "{\"usuario\":\"victima\",\"contrasenia\":\"intento-equivocado\"}";
        String bueno = "{\"usuario\":\"victima\",\"contrasenia\":\"" + CLAVE_CORRECTA + "\"}";

        for (int i = 1; i <= 5; i++) {
            assertThat(enviar("POST", "/api/v1/auth/login", null, malo).statusCode()).as("intento %d", i).isEqualTo(401);
        }
        assertThat(enviar("POST", "/api/v1/auth/login", null, malo).statusCode())
            .as("control: el sexto intento por la ruta normal").isEqualTo(429);

        SoftAssertions soft = new SoftAssertions();
        for (String ruta : List.of("/api/v1/auth/%6cogin", "/api/v1/auth/logi%6E", "/api/v1/%61uth/login")) {
            soft.assertThat(enviar("POST", ruta, null, malo).statusCode()).as("POST %s con cupo agotado", ruta).isEqualTo(429);
        }
        var conClaveCorrecta = enviar("POST", "/api/v1/auth/%6cogin", null, bueno);
        soft.assertThat(conClaveCorrecta.statusCode()).as("contraseña correcta por la ruta codificada").isEqualTo(429);
        soft.assertThat(conClaveCorrecta.body()).as("token emitido tras agotar el cupo").doesNotContain("token");
        soft.assertAll();

        verify(usuarios, times(5)).loadUserByUsername("victima");
    }

    // Formas en que la defensa podria fallar: el filtro toma la IP de X-Forwarded-For (o
    // server.forward-headers-strategy confia en cualquier origen) y el atacante rota el header.
    @Test
    void login_xForwardedForFalsificado_noReiniciaElContador() throws Exception {
        String malo = "{\"usuario\":\"victima\",\"contrasenia\":\"intento-equivocado\"}";
        for (int i = 1; i <= 5; i++) {
            enviar("POST", "/api/v1/auth/login", null, malo, Map.of(
                "X-Forwarded-For", "203.0.113." + i, "X-Real-IP", "203.0.113." + i, "CF-Connecting-IP", "203.0.113." + i));
        }

        var sexto = enviar("POST", "/api/v1/auth/login", null, malo, Map.of(
            "X-Forwarded-For", "198.51.100.77", "X-Real-IP", "198.51.100.77", "CF-Connecting-IP", "198.51.100.77"));

        assertThat(sexto.statusCode()).isEqualTo(429);
        assertThat(sexto.body()).contains("Demasiados intentos");
        verify(usuarios, times(5)).loadUserByUsername("victima");
    }

    // Formas en que la defensa podria fallar: el login distingue "usuario inexistente" de
    // "contraseña incorrecta" (status o mensaje), lo que permite enumerar usuarios del staff.
    @Test
    void login_usuarioInexistenteYContraseniaIncorrecta_respondenIgual() throws Exception {
        var inexistente = enviar("POST", "/api/v1/auth/login", null, "{\"usuario\":\"nadie.aca\",\"contrasenia\":\"intento-equivocado\"}");
        var claveMala = enviar("POST", "/api/v1/auth/login", null, "{\"usuario\":\"victima\",\"contrasenia\":\"intento-equivocado\"}");

        assertThat(inexistente.statusCode()).isEqualTo(401);
        assertThat(claveMala.statusCode()).isEqualTo(401);
        assertThat(inexistente.body()).isEqualTo(claveMala.body());
    }
}
