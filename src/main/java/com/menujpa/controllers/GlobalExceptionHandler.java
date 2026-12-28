package com.menujpa.controllers;

import com.menujpa.services.ReglaNegocioException;
import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectRetrievalFailureException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

// Los controllers solo atrapan ReglaNegocioException (mensajes escritos para el usuario); todo lo
// demas llega aca. Ningun mensaje de excepcion de JPA/Hibernate/SQL/Jackson viaja al cliente: el
// detalle queda en el log del servidor.
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<?> handleValidationErrors(MethodArgumentNotValidException ex) {
        String errors = ex.getBindingResult().getFieldErrors().stream()
            .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
            .collect(Collectors.joining(", "));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .body(Map.of("error", errors));
    }

    @ExceptionHandler(ReglaNegocioException.class)
    public ResponseEntity<?> handleReglaNegocio(ReglaNegocioException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .body(Map.of("error", ex.getMessage()));
    }

    // Ningun codigo de la app tira IllegalArgumentException a proposito: las que llegan vienen de
    // Spring/JPA y su mensaje describe internals.
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<?> handleIllegalArgument(IllegalArgumentException ex) {
        log.warn("Solicitud invalida", ex);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .body(Map.of("error", "Solicitud inválida."));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> handleGenericException(Exception ex) {
        // Validacion de la entidad al persistir (p. ej. un campo mas largo que su @Size): se informa
        // campo y regla, sin la clase, el template ni el resto del texto de Hibernate Validator.
        ConstraintViolationException violaciones = causa(ex, ConstraintViolationException.class);
        if (violaciones != null) {
            String errores = violaciones.getConstraintViolations().stream()
                .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                .sorted()
                .collect(Collectors.joining(", "));
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", errores));
        }
        // FK a un registro inexistente, valor duplicado o fuera de rango en la base.
        if (causa(ex, DataIntegrityViolationException.class) != null
                || causa(ex, ObjectRetrievalFailureException.class) != null
                || causa(ex, EntityNotFoundException.class) != null) {
            log.warn("Datos rechazados por la base", ex);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error",
                "Los datos enviados no son válidos: revisá que los registros relacionados existan y que no estén duplicados."));
        }
        // No devolvemos ex.getMessage() al cliente: puede filtrar detalles internos
        // (queries SQL, paths, nombres de clases). La referencia permite encontrar la traza en el log.
        String referencia = UUID.randomUUID().toString().substring(0, 8);
        log.error("Error no manejado [ref={}]", referencia, ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(Map.of("error", "Error interno del servidor.", "referencia", referencia));
    }

    private static <T extends Throwable> T causa(Throwable ex, Class<T> tipo) {
        for (Throwable t = ex; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (tipo.isInstance(t)) return tipo.cast(t);
        }
        return null;
    }
}
