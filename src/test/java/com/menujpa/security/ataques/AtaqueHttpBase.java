package com.menujpa.security.ataques;

import com.menujpa.entities.Chef;
import com.menujpa.entities.Cliente;
import com.menujpa.entities.Gerente;
import com.menujpa.entities.Mesero;
import com.menujpa.entities.Persona;
import com.menujpa.security.JwtService;
import com.menujpa.security.PasswordHasher;
import com.menujpa.security.MultiRoleUserDetailsService;
import com.menujpa.services.ClienteServiceImpl;
import com.menujpa.services.PagoServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

// Base de los tests de ataque que corren SIN Docker: la app completa (filtros de seguridad,
// Tomcat embebido real, springdoc, Thymeleaf, GlobalExceptionHandler) en un puerto aleatorio,
// con Hibernate arrancando "offline" (sin leer metadatos JDBC) y un MySQL inexistente en
// 127.0.0.1:1. Lo que necesita datos se resuelve con @MockitoBean; cualquier otro acceso a la
// base falla rapido, igual que en una caida real de MySQL.
//
// Las peticiones se mandan con java.net.http sobre el puerto real (no MockMvc) para que la ruta
// cruda llegue a Tomcat tal cual: varios ataques dependen de la diferencia entre la URI cruda y
// la ruta decodificada que usa Spring MVC.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "jwt.secret=" + AtaqueHttpBase.SECRETO_DE_TEST,
    "spring.datasource.url=jdbc:mysql://127.0.0.1:1/sin_base?connectTimeout=1000",
    "spring.datasource.hikari.connection-timeout=1000",
    "spring.jpa.hibernate.ddl-auto=none",
    "spring.jpa.show-sql=false",
    "spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
    "spring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false"
})
abstract class AtaqueHttpBase {

    // Clave solo de test (no es la real: la real viene de la variable de entorno JWT_SECRET).
    static final String SECRETO_DE_TEST = "ataques-clave-solo-para-tests-de-al-menos-32-caracteres";

    @LocalServerPort
    int puerto;

    @Autowired
    JwtService jwtService;

    @MockitoBean
    MultiRoleUserDetailsService usuarios;

    @MockitoBean
    PagoServiceImpl pagoService;

    @MockitoBean
    ClienteServiceImpl clienteService;

    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void usuariosDesconocidosPorDefecto() {
        // Sin esto el mock devuelve null y DaoAuthenticationProvider responde 500 en vez de 401.
        when(usuarios.loadUserByUsername(anyString())).thenThrow(new UsernameNotFoundException("no existe"));
    }

    // Hash fijo de las personas "existentes" de estos tests (BCrypt de una clave que no se usa).
    static final String HASH_VIGENTE = PasswordHasher.hashIfNeeded("Vigente#2026");

    // Token de una persona que existe hoy en la base (el JwtAuthenticationFilter la revalida en
    // cada request): se registra la persona en el mock y se emite el token atado a su contrasenia.
    String tokenDe(String usuario, String rol) {
        when(usuarios.buscarPersonaPorUsuarioYRol(usuario, rol)).thenReturn(persona(usuario, rol, HASH_VIGENTE));
        return jwtService.generarToken(usuario, rol, HASH_VIGENTE);
    }

    static Persona persona(String usuario, String rol, String hash) {
        Persona p = switch (rol) {
            case "CLIENTE" -> new Cliente();
            case "CHEF" -> new Chef();
            case "MESERO" -> new Mesero();
            default -> new Gerente();
        };
        p.setUsuario(usuario);
        p.setContrasenia(hash);
        return p;
    }

    HttpResponse<String> enviar(String metodo, String rutaCruda, String token, String json) throws Exception {
        return enviar(metodo, rutaCruda, token, json, Map.of());
    }

    HttpResponse<String> enviar(String metodo, String rutaCruda, String token, String json,
                                Map<String, String> cabeceras) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puerto + rutaCruda))
            .timeout(Duration.ofSeconds(20))
            .method(metodo, json == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json));
        if (json != null) req.header("Content-Type", "application/json");
        if (token != null) req.header("Authorization", "Bearer " + token);
        cabeceras.forEach(req::header);
        return http.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }
}
