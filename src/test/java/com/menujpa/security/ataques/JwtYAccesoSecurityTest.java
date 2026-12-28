package com.menujpa.security.ataques;

import com.menujpa.entities.Cliente;
import com.menujpa.security.JwtService;
import com.menujpa.security.PasswordHasher;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// Ataques a JWT, control de acceso por rol, exposicion y manejo de errores.
// Un test que FALLA aca es un hallazgo confirmado (ver SECURITY-AUDIT-2026-11-10.md).
// Ninguno de estos tests hace login (los tokens se emiten con el JwtService de la app), asi que
// no consumen el presupuesto del RateLimitFilter salvo los dos que tocan /auth a proposito.
class JwtYAccesoSecurityTest extends AtaqueHttpBase {

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    // Formas en que la defensa podria fallar:
    // - el filtro acepta alg "none" (parse sin verificar firma, p. ej. parse() en vez de parseSignedClaims());
    // - el filtro lee los claims antes de verificar la firma (rol GERENTE inyectado en el payload);
    // - se honra un kid/jku del header y se busca la clave donde dice el atacante;
    // - no se valida exp;
    // - el test es vacuo porque /pagos esta abierto: por eso el control con un token legitimo debe dar 200.
    @Test
    void jwt_tokensForjadosAlteradosOVencidos_sonRechazadosSinTocarLosPagos() throws Exception {
        when(pagoService.findAll()).thenReturn(List.of());

        var control = enviar("GET", "/api/v1/pagos", tokenDe("gerente.real", "GERENTE"), null);
        assertThat(control.statusCode()).as("control: un GERENTE legitimo lee los pagos").isEqualTo(200);

        long exp = System.currentTimeMillis() / 1000 + 3600;
        String payloadGerente = "{\"sub\":\"atacante\",\"rol\":\"GERENTE\",\"exp\":" + exp + "}";
        String algNone = b64("{\"alg\":\"none\",\"typ\":\"JWT\"}") + "." + b64(payloadGerente) + ".";

        String deCliente = tokenDe("cliente.carla", "CLIENTE");
        String[] partes = deCliente.split("\\.");
        String payloadOriginal = new String(Base64.getUrlDecoder().decode(partes[1]), StandardCharsets.UTF_8);
        String rolCambiado = partes[0] + "." + b64(payloadOriginal.replace("\"CLIENTE\"", "\"GERENTE\"")) + "." + partes[2];

        var claveAtacante = Keys.hmacShaKeyFor("clave-del-atacante-tambien-de-32-caracteres-o-mas".getBytes(StandardCharsets.UTF_8));
        String conKidYJku = Jwts.builder()
            .header().keyId("../../../../dev/null").jwkSetUrl(URI.create("http://127.0.0.1:1/jwks.json")).and()
            .subject("atacante").claim("rol", "GERENTE")
            .expiration(new Date(System.currentTimeMillis() + 3_600_000))
            .signWith(claveAtacante).compact();

        String vencido = new JwtService(SECRETO_DE_TEST, -60_000L).generarToken("gerente.real", "GERENTE", HASH_VIGENTE);

        SoftAssertions soft = new SoftAssertions();
        for (var caso : Map.of("alg none", algNone, "rol cambiado sin re-firmar", rolCambiado,
                               "firmado con otra clave + kid/jku", conKidYJku, "vencido", vencido).entrySet()) {
            var r = enviar("GET", "/api/v1/pagos", caso.getValue(), null);
            soft.assertThat(r.statusCode()).as("token %s", caso.getKey()).isEqualTo(401);
            soft.assertThat(r.body()).as("token %s: cuerpo", caso.getKey()).doesNotContain("monto");
        }
        soft.assertAll();
        verify(pagoService, org.mockito.Mockito.times(1)).findAll(); // solo el control
    }

    // Formas en que la defensa podria fallar:
    // - el filtro confia en el claim "rol" y nunca vuelve a mirar la base: un gerente despedido
    //   (borrado) o degradado conserva su rol hasta que vence el token (24 h por defecto);
    // - lo mismo tras cambiar la contraseña: el token robado sigue sirviendo.
    // - el filtro revalida contra la base solo si el token trae la huella de la contraseña, y un
    //   token sin huella (formato anterior al arreglo) sigue entrando;
    // - el test es vacuo si /pagos rechaza a todos: por eso el control con un gerente vigente da 200.
    // Escenarios: los tokens se emitieron cuando las cuentas estaban vigentes; despues una se borra
    // y a otra le cambian la contraseña. (El cambio de rol real, contra MySQL, esta en
    // e2e/RevocacionTokenIT.)
    @Test
    void jwt_usuarioBorradoConTokenVigente_pierdeElAcceso() throws Exception {
        when(pagoService.findAll()).thenReturn(List.of());
        String vigente = tokenDe("gerente.real", "GERENTE");
        String tokenPrevioAlDespido = tokenDe("gerente.despedido", "GERENTE");
        String tokenPrevioAlCambioDeClave = tokenDe("gerente.robado", "GERENTE");
        String sinHuella = jwtService.generarToken("gerente.real", "GERENTE");

        when(usuarios.buscarPersonaPorUsuarioYRol("gerente.despedido", "GERENTE")).thenReturn(null);
        when(usuarios.buscarPersonaPorUsuarioYRol("gerente.robado", "GERENTE"))
            .thenReturn(persona("gerente.robado", "GERENTE", PasswordHasher.hashIfNeeded("Nueva#2026")));

        assertThat(enviar("GET", "/api/v1/pagos", vigente, null).statusCode()).as("control: gerente vigente").isEqualTo(200);
        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(enviar("GET", "/api/v1/pagos", tokenPrevioAlDespido, null).statusCode())
            .as("token de un usuario que ya no existe").isEqualTo(401);
        soft.assertThat(enviar("GET", "/api/v1/pagos", tokenPrevioAlCambioDeClave, null).statusCode())
            .as("token emitido antes del cambio de contraseña").isEqualTo(401);
        soft.assertThat(enviar("GET", "/api/v1/pagos", sinHuella, null).statusCode())
            .as("token firmado pero sin huella de credencial").isEqualTo(401);
        soft.assertAll();
        verify(pagoService, org.mockito.Mockito.times(1)).findAll(); // solo el control
    }

    // Formas en que la defensa podria fallar:
    // - una regla de SecurityConfig cubre GET pero no PUT/DELETE (o al reves);
    // - el orden de los matchers deja que el permitAll de GET /api/v1/** gane;
    // - el CHEF hereda acceso a PII de clientes.
    // Se verifica tambien que el servicio NUNCA se ejecuto (no solo el status).
    @Test
    void autorizacion_clienteYChefContraRutasDeGerente_reciben403SinEjecutarNada() throws Exception {
        String cliente = tokenDe("cliente.carla", "CLIENTE");
        String chef = tokenDe("chef.elena", "CHEF");
        String clienteJson = "{\"nombre\":\"X\",\"apellido\":\"Y\",\"usuario\":\"cliente.carla\",\"contrasenia\":\"Nueva#2026x\"}";

        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(enviar("GET", "/api/v1/pagos", cliente, null).statusCode()).as("CLIENTE GET /pagos").isEqualTo(403);
        soft.assertThat(enviar("GET", "/api/v1/clientes", cliente, null).statusCode()).as("CLIENTE GET /clientes").isEqualTo(403);
        soft.assertThat(enviar("GET", "/api/v1/clientes/1", chef, null).statusCode()).as("CHEF GET /clientes/1").isEqualTo(403);
        soft.assertThat(enviar("PUT", "/api/v1/clientes/2", cliente, clienteJson).statusCode()).as("CLIENTE PUT /clientes/2").isEqualTo(403);
        soft.assertThat(enviar("DELETE", "/api/v1/clientes/2", cliente, null).statusCode()).as("CLIENTE DELETE /clientes/2").isEqualTo(403);
        soft.assertThat(enviar("POST", "/api/v1/pagos/generar", chef, "{\"empleadoId\":1,\"rol\":\"CHEF\"}").statusCode())
            .as("CHEF POST /pagos/generar").isEqualTo(403);
        soft.assertThat(enviar("POST", "/api/v1/pedidos/tomar", cliente, "{\"clienteIds\":[1],\"alimentoIds\":[1]}").statusCode())
            .as("CLIENTE POST /pedidos/tomar").isEqualTo(403);
        soft.assertThat(enviar("POST", "/api/v1/menus", cliente, "{\"nombre\":\"Hack\"}").statusCode()).as("CLIENTE POST /menus").isEqualTo(403);
        soft.assertThat(enviar("GET", "/api/v1/pedidos", null, null).statusCode()).as("anonimo GET /pedidos").isEqualTo(401);
        soft.assertAll();
        verifyNoInteractions(pagoService, clienteService);
    }

    // Formas en que la defensa podria fallar:
    // - las reglas usan requestMatchers(HttpMethod.GET, ...) y una peticion HEAD no matchea GET, asi
    //   que cae en anyRequest().authenticated(); Spring MVC resuelve HEAD con el handler del GET y
    //   ejecuta el listado igual (sin cuerpo, pero con Content-Length y el trabajo en la base);
    // - el arreglo bloquea HEAD para todos (denyAll) en vez de darle la misma regla que GET: el
    //   GERENTE tambien tiene que poder hacer HEAD, y un anonimo recibir 401 como en GET.
    @Test
    void autorizacion_headDeClienteSobrePagos_noEjecutaElListadoDeNomina() throws Exception {
        when(pagoService.findAll()).thenReturn(List.of());
        String cliente = tokenDe("cliente.carla", "CLIENTE");
        String chef = tokenDe("chef.elena", "CHEF");

        assertThat(enviar("GET", "/api/v1/pagos", cliente, null).statusCode()).as("control: GET bloqueado").isEqualTo(403);
        SoftAssertions soft = new SoftAssertions();
        soft.assertThat(enviar("HEAD", "/api/v1/pagos", cliente, null).statusCode()).as("CLIENTE HEAD /api/v1/pagos").isEqualTo(403);
        soft.assertThat(enviar("HEAD", "/api/v1/pagos/7", chef, null).statusCode()).as("CHEF HEAD /api/v1/pagos/7").isEqualTo(403);
        soft.assertThat(enviar("HEAD", "/api/v1/clientes", chef, null).statusCode()).as("CHEF HEAD /api/v1/clientes").isEqualTo(403);
        soft.assertThat(enviar("HEAD", "/api/v1/pagos", null, null).statusCode()).as("anonimo HEAD /api/v1/pagos").isEqualTo(401);
        soft.assertAll();
        verify(pagoService, never()).findAll();
        verifyNoInteractions(clienteService);

        var gerente = enviar("HEAD", "/api/v1/pagos", tokenDe("gerente.real", "GERENTE"), null);
        assertThat(gerente.statusCode()).as("GERENTE HEAD /api/v1/pagos (misma regla que GET)").isEqualTo(200);
        verify(pagoService).findAll();
    }

    // Formas en que la defensa podria fallar:
    // - el registro bindea la entidad Cliente (o un DTO con id/rol) y el atacante fija su id
    //   (sobrescribe a otro cliente) o su rol;
    // - el rol del token sale del cuerpo en vez de estar fijo.
    @Test
    void registro_camposExtraIdRolYSalario_seIgnoran() throws Exception {
        when(usuarios.existeUsuario(anyString())).thenReturn(false);
        when(clienteService.save(any(Cliente.class))).thenAnswer(inv -> inv.getArgument(0));

        var r = enviar("POST", "/api/v1/auth/registrarse", null, """
            {"nombre":"Eva","apellido":"Atacante","usuario":"eva.atacante","contrasenia":"Atacante#2026",
             "id":1,"rol":"GERENTE","salario":999999,"tipo":"Gerente"}""");

        assertThat(r.statusCode()).isEqualTo(201);
        assertThat(r.body()).contains("\"rol\":\"CLIENTE\"").doesNotContain("GERENTE");
        ArgumentCaptor<Cliente> guardado = ArgumentCaptor.forClass(Cliente.class);
        verify(clienteService).save(guardado.capture());
        assertThat(guardado.getValue().getId()).as("id fijado por el atacante").isNull();
        assertThat(guardado.getValue().getContrasenia()).as("la contraseña llega al servicio, que la hashea").isEqualTo("Atacante#2026");
    }

    // Formas en que la defensa podria fallar:
    // - BaseControllerImpl/AuthController devuelven e.getMessage() en sus catch, salteando el
    //   GlobalExceptionHandler que ya oculta detalles: una caida de MySQL (o una violacion de
    //   constraint) le llega al visitante con el texto del driver/JPA.
    // Ruta publica (GET /api/v1/menus/{id} es permitAll): lo ve cualquier anonimo.
    @Test
    void errores_baseDeDatosCaida_noFiltraDetallesInternosAUnAnonimo() throws Exception {
        var r = enviar("GET", "/api/v1/menus/1", null, null);

        String cuerpo = r.body().toLowerCase();
        assertThat(r.statusCode()).as("status").isGreaterThanOrEqualTo(400);
        assertThat(cuerpo).as("cuerpo de error expuesto a un anonimo")
            .doesNotContain("jdbc", "sql", "communications link", "hikari", "hibernate", "jpa",
                            "entitymanager", "exception", "connection");
    }

    // Formas en que la defensa podria fallar:
    // - el JSON malformado devuelve el mensaje de Jackson (clase DTO, posicion, payload);
    // - server.error.include-stacktrace queda en always.
    @Test
    void errores_jsonMalformadoEnLogin_noFiltraClasesNiTraza() throws Exception {
        var r = enviar("POST", "/api/v1/auth/login", null, "{\"usuario\": \"x\", \"contrasenia\": ");

        assertThat(r.statusCode()).isGreaterThanOrEqualTo(400);
        assertThat(r.body()).doesNotContain("com.menujpa", "Jackson", "JSON parse", "trace", "at org.", "Exception");
    }

    // Formas en que la defensa podria fallar: alguien agrega spring-boot-starter-actuator y
    // expone /actuator/env o /actuator/heapdump sin auth.
    @Test
    void exposicion_actuator_noRespondeDatos() throws Exception {
        for (String ruta : List.of("/actuator", "/actuator/env", "/actuator/heapdump", "/actuator/health")) {
            var r = enviar("GET", ruta, null, null);
            assertThat(r.statusCode()).as(ruta).isNotEqualTo(200);
        }
    }

    // Formas en que la defensa podria fallar: se desactivan los headers por defecto de Spring
    // Security (headers().disable()) o una pagina se puede embeber en un iframe ajeno.
    @Test
    void cabeceras_paginaDeLogin_traeLasBasicasDeSpringSecurity() throws Exception {
        var r = enviar("GET", "/login", null, null);

        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
        assertThat(r.headers().firstValue("X-Frame-Options")).hasValue("DENY");
        assertThat(r.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
    }

    // Formas en que la defensa podria fallar: CORS con origen "*" Y allowCredentials=true, que
    // permitiria a cualquier sitio leer respuestas autenticadas por cookie.
    @Test
    void cors_origenAjeno_noRecibePermisoDeCredenciales() throws Exception {
        var r = enviar("OPTIONS", "/api/v1/auth/contrasenia", null, null, Map.of(
            "Origin", "https://evil.example",
            "Access-Control-Request-Method", "PUT",
            "Access-Control-Request-Headers", "authorization,content-type"));

        assertThat(r.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();
    }

    private static String b64(String s) {
        return B64.encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }
}
