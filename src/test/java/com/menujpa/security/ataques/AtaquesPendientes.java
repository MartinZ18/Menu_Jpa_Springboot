package com.menujpa.security.ataques;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// Ataques de hallazgos ABIERTOS (no aprobados para arreglar todavia, ver
// SECURITY-AUDIT-2026-11-10.md): hoy fallan a proposito. El nombre no termina en Test ni IT para
// que `./mvnw test` y `./mvnw verify` no los corran y la suite normal quede verde. Se corren a pedido:
//   ./mvnw test -Dtest=AtaquesPendientes -Dsurefire.failIfNoSpecifiedTests=false
// Cuando se arregle uno, mover su test a JwtYAccesoSecurityTest para que quede como guardia.
class AtaquesPendientes extends AtaqueHttpBase {

    // SEC-05
    // Formas en que la defensa podria fallar: /v3/api-docs y /swagger-ui quedan en permitAll y en
    // produccion le entregan a cualquiera el mapa completo de endpoints, parametros y DTOs.
    @Test
    void exposicion_documentacionOpenApi_noEsPublicaParaUnAnonimo() throws Exception {
        var docs = enviar("GET", "/v3/api-docs", null, null);
        var ui = enviar("GET", "/swagger-ui/index.html", null, null);

        assertThat(docs.statusCode()).as("GET /v3/api-docs anonimo").isIn(401, 403, 404);
        assertThat(docs.body()).doesNotContain("/api/v1/pagos/generar");
        assertThat(ui.statusCode()).as("GET /swagger-ui/index.html anonimo").isIn(401, 403, 404);
    }

    // SEC-06
    // Formas en que la defensa podria fallar: el JWT vive en localStorage (api.js), asi que
    // cualquier XSS lo roba; sin Content-Security-Policy no hay una segunda barrera que bloquee
    // scripts inyectados o su envio a un host externo.
    @Test
    void cabeceras_paginaDeLogin_traeContentSecurityPolicyRestrictiva() throws Exception {
        var r = enviar("GET", "/login", null, null);

        String csp = r.headers().firstValue("Content-Security-Policy").orElse("");
        assertThat(csp).as("Content-Security-Policy").contains("script-src").doesNotContain("'unsafe-inline' 'unsafe-eval'");
        assertThat(csp).contains("connect-src");
    }
}
