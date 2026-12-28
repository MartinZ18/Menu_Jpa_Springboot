package com.menujpa.e2e;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// Un JWT emitido tiene que dejar de valer cuando la persona se borra, cambia de rol o cambia la
// contraseña (SEC-02 de SECURITY-AUDIT-2026-11-10.md), sin esperar a que venza.
//
// Formas en que la defensa podria fallar:
// - el filtro confia en el claim "rol" del token y no mira la base: el mesero borrado sigue
//   entrando, y si lo recrean como chef su token viejo de MESERO sigue listando clientes;
// - la revalidacion busca al usuario en cualquier tabla (no en la del rol del token), asi que tras
//   el cambio de rol el token viejo "encuentra" a la persona y conserva permisos de MESERO;
// - el cambio de contraseña no invalida los tokens anteriores (un token robado sobrevive);
// - el arreglo invalida tambien la sesion de quien cambio la contraseña y no le da un token nuevo
//   (el frontend la desloguearia al instante), o el token nuevo no sirve.
//
// Presupuesto de rate limit: 5 llamadas a /auth/login|registrarse (limite: 5 por minuto por IP).
class RevocacionTokenIT extends E2EBase {

    @Test
    void token_dejaDeValerAlBorrarCambiarDeRolOCambiarLaContrasenia() {
        crearGerenteInicial("gerente.rev", "Gerente#2026");
        String tokenGerente = login("gerente.rev", "Gerente#2026", "GERENTE");

        http.seccion("Un mesero vigente lista clientes (control)");
        var alta = http.post("/api/v1/meseros", tokenGerente, Map.of(
            "nombre", "Dario", "apellido", "Mesero", "usuario", "mesero.dario", "contrasenia", "Mesero#2026"));
        assertThat(alta.status()).isEqualTo(200);
        long idMesero = alta.cuerpo().path("id").asLong();
        String tokenMesero = login("mesero.dario", "Mesero#2026", "MESERO");
        assertThat(http.get("/api/v1/clientes", tokenMesero).status()).as("control: mesero vigente").isEqualTo(200);

        http.seccion("El gerente borra al mesero: su token deja de valer");
        assertThat(http.delete("/api/v1/meseros/" + idMesero, tokenGerente).status()).isEqualTo(204);
        assertThat(http.get("/api/v1/clientes", tokenMesero).status()).as("token de un mesero borrado").isEqualTo(401);

        http.seccion("Lo recrean como chef con el mismo usuario: el token viejo de MESERO sigue sin valer");
        var comoChef = http.post("/api/v1/chefs", tokenGerente, Map.of(
            "nombre", "Dario", "apellido", "Chef", "usuario", "mesero.dario", "contrasenia", "Mesero#2026"));
        assertThat(comoChef.status()).isEqualTo(200);
        assertThat(http.get("/api/v1/clientes", tokenMesero).status()).as("token MESERO tras pasar a CHEF").isEqualTo(401);
        assertThat(http.get("/api/v1/pedidos", tokenMesero).status()).as("token MESERO tras pasar a CHEF: pedidos").isEqualTo(401);
        String tokenChef = login("mesero.dario", "Mesero#2026", "CHEF");
        assertThat(http.get("/api/v1/clientes", tokenChef).status()).as("como CHEF ya no lista clientes").isEqualTo(403);
        assertThat(http.get("/api/v1/pedidos", tokenChef).status()).as("como CHEF ve pedidos").isEqualTo(200);

        http.seccion("Una clienta cambia la contraseña: el token anterior muere y recibe uno nuevo");
        var registro = http.post("/api/v1/auth/registrarse", null, Map.of(
            "nombre", "Carla", "apellido", "Suarez", "usuario", "cliente.carla", "contrasenia", "Clienta#2026"));
        assertThat(registro.status()).isEqualTo(201);
        String tokenViejo = registro.cuerpo().path("token").asText();
        assertThat(http.get("/api/v1/reservas", tokenViejo).status()).as("control: token recien emitido").isEqualTo(200);

        var cambio = http.put("/api/v1/auth/contrasenia", tokenViejo, Map.of(
            "contraseniaActual", "Clienta#2026", "contraseniaNueva", "OtraClave#2026"));
        assertThat(cambio.status()).isEqualTo(200);
        String tokenNuevo = cambio.cuerpo().path("token").asText();
        assertThat(tokenNuevo).isNotBlank().isNotEqualTo(tokenViejo);

        assertThat(http.get("/api/v1/reservas", tokenViejo).status()).as("token anterior al cambio").isEqualTo(401);
        assertThat(http.get("/api/v1/reservas", tokenNuevo).status()).as("token devuelto por el cambio").isEqualTo(200);
        assertThat(login("cliente.carla", "OtraClave#2026", "CLIENTE")).isNotBlank();
    }

    private String login(String usuario, String contrasenia, String rolEsperado) {
        var res = http.post("/api/v1/auth/login", null, Map.of("usuario", usuario, "contrasenia", contrasenia));
        assertThat(res.status()).as("login de %s", usuario).isEqualTo(200);
        assertThat(res.cuerpo().path("rol").asText()).isEqualTo(rolEsperado);
        return res.cuerpo().path("token").asText();
    }
}
