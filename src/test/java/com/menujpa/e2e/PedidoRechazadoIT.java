package com.menujpa.e2e;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// Un pedido rechazado no puede dejar cambios a medias. Formas en que podria fallar:
// - el cambio de clientes se guarda aunque despues se rechace un alimento inexistente;
// - se pierden los alimentos o el total que el pedido ya tenia;
// - despues del rechazo el pedido queda trabado y una modificacion valida ya no funciona.
//
// Presupuesto de rate limit: 4 llamadas a /auth/* (limite: 5 por minuto por IP).
class PedidoRechazadoIT extends E2EBase {

    @Test
    void modificarPedido_alimentoInexistente_noGuardaNingunCambio() {
        crearGerenteInicial("gerente.rechazo", "Gerente#2026");
        String gerente = token("/api/v1/auth/login", Map.of("usuario", "gerente.rechazo", "contrasenia", "Gerente#2026"));
        assertThat(http.post("/api/v1/meseros", gerente, Map.of("nombre", "Ana", "apellido", "Mesero",
            "usuario", "mesero.rechazo", "contrasenia", "MeseroAna#2026")).status()).isEqualTo(200);
        long milanesa = alimento(gerente, "Milanesa", 8500.0);
        long limonada = alimento(gerente, "Limonada", 2300.5);
        long carla = clienta("carla.rechazo", "Carla");
        long julia = clienta("julia.rechazo", "Julia");
        String mesera = token("/api/v1/auth/login", Map.of("usuario", "mesero.rechazo", "contrasenia", "MeseroAna#2026"));

        var tomado = http.post("/api/v1/pedidos/tomar", mesera, Map.of(
            "clienteIds", List.of(carla), "alimentoIds", List.of(milanesa, limonada)));
        assertThat(tomado.status()).isEqualTo(201);
        long pedido = tomado.cuerpo().path("id").asLong();

        http.seccion("Cambia la clienta y agrega un alimento que no existe");
        var rechazo = http.put("/api/v1/pedidos/" + pedido + "/modificar", mesera, Map.of(
            "clienteIds", List.of(julia), "alimentoIds", List.of(milanesa, 999_999)));
        assertThat(rechazo.status()).isEqualTo(400);
        assertThat(rechazo.cuerpo().path("error").asText()).isEqualTo("Alimento no encontrado con id: 999999");

        assertThat(clientesDe(pedido)).containsExactly(carla);
        assertThat(alimentosDe(pedido)).containsExactlyInAnyOrder(milanesa, limonada);
        assertThat(totalDe(pedido)).isEqualTo(10800.5);

        http.seccion("La misma modificacion, con alimentos validos, funciona");
        var valido = http.put("/api/v1/pedidos/" + pedido + "/modificar", mesera, Map.of(
            "clienteIds", List.of(julia), "alimentoIds", List.of(limonada)));
        assertThat(valido.status()).isEqualTo(200);
        assertThat(clientesDe(pedido)).containsExactly(julia);
        assertThat(alimentosDe(pedido)).containsExactly(limonada);
        assertThat(totalDe(pedido)).isEqualTo(2300.5);
    }

    private String token(String ruta, Map<String, String> cuerpo) {
        var res = http.post(ruta, null, cuerpo);
        assertThat(res.status()).isBetween(200, 201);
        return res.cuerpo().path("token").asText();
    }

    private long clienta(String usuario, String nombre) {
        token("/api/v1/auth/registrarse", Map.of("nombre", nombre, "apellido", "Suarez",
            "usuario", usuario, "contrasenia", "Clienta#2026"));
        return jdbc.queryForObject("SELECT id FROM cliente WHERE usuario = ?", Long.class, usuario);
    }

    private long alimento(String gerente, String nombre, double precio) {
        return http.post("/api/v1/alimentos", gerente, Map.of("nombre", nombre, "precio", precio))
            .cuerpo().path("id").asLong();
    }

    private List<Long> clientesDe(long pedido) {
        return jdbc.queryForList("SELECT id_cliente FROM pedido_cliente WHERE id_pedido = ?", Long.class, pedido);
    }

    private List<Long> alimentosDe(long pedido) {
        return jdbc.queryForList("SELECT id_alimento FROM pedido_alimento WHERE id_pedido = ?", Long.class, pedido);
    }

    private double totalDe(long pedido) {
        return jdbc.queryForObject("SELECT precio_total_pedido FROM pedido WHERE id = ?", Double.class, pedido);
    }
}
