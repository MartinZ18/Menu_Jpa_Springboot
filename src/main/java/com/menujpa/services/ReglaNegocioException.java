package com.menujpa.services;

// Error de negocio cuyo mensaje se escribio para el usuario final ("La mesa ya esta reservada...").
// Es lo unico que los controllers devuelven tal cual; cualquier otra excepcion (JPA, SQL, Hibernate
// Validator, base caida) sigue de largo al GlobalExceptionHandler, que no expone su mensaje.
public class ReglaNegocioException extends Exception {

    public ReglaNegocioException(String mensaje) {
        super(mensaje);
    }
}
