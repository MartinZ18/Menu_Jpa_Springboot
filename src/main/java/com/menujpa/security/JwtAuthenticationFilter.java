package com.menujpa.security;

import com.menujpa.entities.Persona;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final MultiRoleUserDetailsService usuarios;

    public JwtAuthenticationFilter(JwtService jwtService, MultiRoleUserDetailsService usuarios) {
        this.jwtService = jwtService;
        this.usuarios = usuarios;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                     @NonNull FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7);
            if (jwtService.esValido(token)) {
                Claims claims = jwtService.parseToken(token);
                String usuario = claims.getSubject();
                String rol = claims.get("rol", String.class);
                // La firma solo prueba que el token lo emitimos nosotros, no que siga vigente: se
                // revalida contra la base (una consulta, a la tabla del rol del token) que la persona
                // siga existiendo con ese rol y con la misma contrasenia que cuando se emitio. Si la
                // borraron, cambio de rol o de contrasenia, el request queda anonimo (401/403).
                Persona persona = usuarios.buscarPersonaPorUsuarioYRol(usuario, rol);
                if (persona != null && jwtService.credencialVigente(claims, persona.getContrasenia())) {
                    var authentication = new UsernamePasswordAuthenticationToken(
                        usuario, null, List.of(new SimpleGrantedAuthority("ROLE_" + rol)));
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                }
            }
        }
        filterChain.doFilter(request, response);
    }
}
