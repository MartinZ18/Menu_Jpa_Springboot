package com.menujpa.services;

import com.menujpa.entities.Cliente;
import com.menujpa.entities.Mesa;
import com.menujpa.entities.Reserva;
import com.menujpa.repositories.BaseRepository;
import com.menujpa.repositories.ClienteRepository;
import com.menujpa.repositories.MesaRepository;
import com.menujpa.repositories.ReservaRepository;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalTime;
import java.util.Date;
import java.util.List;

@Service
public class ReservaServiceImpl extends BaseServiceImpl<Reserva, Long> implements ReservaService {

    @Autowired private ClienteRepository clienteRepository;
    @Autowired private MesaRepository mesaRepository;
    @Autowired private ReservaRepository reservaRepository;

    public ReservaServiceImpl(BaseRepository<Reserva, Long> baseRepository) { super(baseRepository); }

    @Override @Transactional
    public Reserva reservarMesa(String clienteUsuario, Long mesaId, Date fecha, String horaInicio, String horaFin,
                                 Integer cantidadPersonas) throws Exception {
        Cliente cliente = clienteRepository.findByUsuario(clienteUsuario)
            .orElseThrow(() -> new ReglaNegocioException("Cliente no encontrado: " + clienteUsuario));

        // Lock pesimista (SELECT ... FOR UPDATE) sobre la mesa: sin esto, dos reservas
        // concurrentes para el mismo horario podrian pasar el chequeo de solapamiento las
        // dos antes de que ninguna haga commit (TOCTOU) y terminar con una doble reserva.
        // Al bloquear la fila de la mesa, la segunda transaccion espera a que la primera
        // termine y recien ahi hace su propio chequeo, ya viendo la reserva nueva. Otras
        // mesas no se ven afectadas -- el lock es por fila, no global.
        Mesa mesa = mesaRepository.findByIdForUpdate(mesaId)
            .orElseThrow(() -> new ReglaNegocioException("Mesa no encontrada con id: " + mesaId));

        if (cantidadPersonas > mesa.getCapacidad())
            throw new ReglaNegocioException("La mesa " + mesa.getNumero() + " tiene capacidad para "
                + mesa.getCapacidad() + " personas.");

        LocalTime inicio = LocalTime.parse(horaInicio);
        LocalTime fin = LocalTime.parse(horaFin);
        if (!fin.isAfter(inicio))
            throw new ReglaNegocioException("La hora de fin debe ser posterior a la hora de inicio.");

        List<Reserva> reservasDelDia = reservaRepository.findByMesaIdAndFechaAndEstado(mesaId, fecha, "ACTIVA");
        for (Reserva existente : reservasDelDia) {
            LocalTime otroInicio = LocalTime.parse(existente.getHoraInicio());
            LocalTime otroFin = LocalTime.parse(existente.getHoraFin());
            boolean solapa = inicio.isBefore(otroFin) && otroInicio.isBefore(fin);
            if (solapa)
                throw new ReglaNegocioException("La mesa " + mesa.getNumero() + " ya está reservada de "
                    + existente.getHoraInicio() + " a " + existente.getHoraFin() + " ese día.");
        }

        Reserva reserva = new Reserva();
        reserva.setCliente(cliente);
        reserva.setMesa(mesa);
        reserva.setFecha(fecha);
        reserva.setHoraInicio(horaInicio);
        reserva.setHoraFin(horaFin);
        reserva.setCantidadPersonas(cantidadPersonas);
        reserva.setEstado("ACTIVA");

        return baseRepository.save(reserva);
    }

    @Override @Transactional
    public void cancelarReservacion(Long reservaId, String usuarioSolicitante, boolean esGerente) throws Exception {
        Reserva reserva = baseRepository.findById(reservaId)
            .orElseThrow(() -> new ReglaNegocioException("Reserva no encontrada con id: " + reservaId));

        if (!esGerente && !reserva.getCliente().getUsuario().equals(usuarioSolicitante))
            throw new ReglaNegocioException("No podés cancelar una reserva que no es tuya.");

        if ("CANCELADA".equals(reserva.getEstado()))
            throw new ReglaNegocioException("La reserva ya estaba cancelada.");

        reserva.setEstado("CANCELADA");
        baseRepository.save(reserva);
    }

    @Override
    public List<Reserva> misReservas(String clienteUsuario) throws Exception {
        return reservaRepository.findByClienteUsuario(clienteUsuario);
    }

    @Override
    public Reserva obtenerParaUsuario(Long reservaId, String usuarioSolicitante, boolean esStaff) throws Exception {
        Reserva reserva = baseRepository.findById(reservaId)
            .orElseThrow(() -> new ReglaNegocioException("Entidad no encontrada con id: " + reservaId));

        if (!esStaff && !reserva.getCliente().getUsuario().equals(usuarioSolicitante))
            throw new ReglaNegocioException("No podés ver una reserva que no es tuya.");

        return reserva;
    }
}
