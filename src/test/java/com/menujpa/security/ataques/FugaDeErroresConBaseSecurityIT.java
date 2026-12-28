package com.menujpa.security.ataques;

import com.menujpa.entities.Gerente;
import com.menujpa.repositories.GerenteRepository;
import com.menujpa.security.PasswordHasher;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

// Fuga de detalles internos en respuestas de error, contra un MySQL 8 real (Testcontainers).
// Requiere Docker: sin Docker FALLA a proposito (igual que los E2E de com.menujpa.e2e).
// Corre con `./mvnw verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=FugaDeErroresConBaseSecurityIT`.
//
// Formas en que la defensa podria fallar:
// - AuthController.registrarse y BaseControllerImpl devuelven e.getMessage() en sus catch: una
//   ConstraintViolationException de Hibernate Validator (al persistir) o una
//   DataIntegrityViolationException de MySQL viajan al cliente con nombres de clases, tablas,
//   constraints y la sentencia SQL;
// - el registro es anonimo, asi que cualquiera puede provocarlo;
// - aunque el mensaje se oculte, la fila podria quedar escrita a medias.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "jwt.secret=ataques-it-clave-solo-para-tests-de-al-menos-32-caracteres",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "spring.jpa.show-sql=false"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FugaDeErroresConBaseSecurityIT {

    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0");

    static {
        MYSQL.start();
    }

    @DynamicPropertySource
    static void conectarMysql(DynamicPropertyRegistry registro) {
        registro.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registro.add("spring.datasource.username", MYSQL::getUsername);
        registro.add("spring.datasource.password", MYSQL::getPassword);
    }

    @LocalServerPort
    int puerto;

    @Autowired
    GerenteRepository gerenteRepository;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void errores_violacionesDeConstraintEnLaBase_noLleganAlCliente() throws Exception {
        Gerente gerente = new Gerente();
        gerente.setNombre("Gerencia");
        gerente.setApellido("Ataques");
        gerente.setUsuario("gerente.ataques");
        gerente.setContrasenia(PasswordHasher.hashIfNeeded("Gerente#2026"));
        gerenteRepository.save(gerente);

        String usuarioLargo = "u".repeat(150); // RegistroRequest no limita el largo; la entidad si (max 100)
        var registro = post("/api/v1/auth/registrarse", null, """
            {"nombre":"Eva","apellido":"Larga","usuario":"%s","contrasenia":"Atacante#2026"}""".formatted(usuarioLargo));

        var login = post("/api/v1/auth/login", null, "{\"usuario\":\"gerente.ataques\",\"contrasenia\":\"Gerente#2026\"}");
        assertThat(login.statusCode()).as("login del gerente").isEqualTo(200);
        String token = login.body().replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
        var menuHuerfano = post("/api/v1/menus", token, "{\"nombre\":\"Menu fantasma\",\"gerente\":{\"id\":999999}}");

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(registro.statusCode()).as("registro con usuario de 150 caracteres").isEqualTo(400);
        soft.assertThat(registro.body()).as("registro: cuerpo")
            .doesNotContain("com.menujpa", "ConstraintViolationImpl", "rootBeanClass", "messageTemplate", "persist");
        soft.assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM cliente", Long.class)).as("clientes guardados").isZero();

        soft.assertThat(menuHuerfano.statusCode()).as("menu con gerente inexistente").isEqualTo(400);
        soft.assertThat(menuHuerfano.body().toLowerCase()).as("menu: cuerpo")
            .doesNotContain("insert into", "foreign key", "constraint", "sql", "gerente_id");
        soft.assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM menu", Long.class)).as("menus guardados").isZero();
        soft.assertAll();
    }

    private HttpResponse<String> post(String ruta, String token, String json) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puerto + ruta))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json));
        if (token != null) req.header("Authorization", "Bearer " + token);
        return http.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }
}
