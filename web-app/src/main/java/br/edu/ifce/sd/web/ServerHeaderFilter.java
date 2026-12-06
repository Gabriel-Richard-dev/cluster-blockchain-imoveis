package br.edu.ifce.sd.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Adiciona o cabeçalho X-Servidor (WEB-01/WEB-02) a todas as respostas (RF07). */
@Component
public class ServerHeaderFilter extends OncePerRequestFilter {

    private final WebProperties props;

    public ServerHeaderFilter(WebProperties props) {
        this.props = props;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        res.setHeader("X-Servidor", props.serverName());
        res.setHeader("Cache-Control", "no-store");
        chain.doFilter(req, res);
    }
}
