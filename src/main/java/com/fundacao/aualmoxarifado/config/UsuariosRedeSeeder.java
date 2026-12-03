package com.fundacao.aualmoxarifado.config;

import com.fundacao.aualmoxarifado.domain.OrigemUsuario;
import com.fundacao.aualmoxarifado.domain.PerfilUsuario;
import com.fundacao.aualmoxarifado.domain.Usuario;
import com.fundacao.aualmoxarifado.repository.UsuarioRepository;
import com.fundacao.aualmoxarifado.service.UsuarioService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Com o login pela rede ligado, garante o cadastro dos administradores listados em
 * {@code app.ad.administradores} (AD_ADMINISTRADORES) como conta da rede com perfil
 * ADMIN — assim já aparecem em Usuários e entram com a senha do Windows.
 *
 * Idempotente e conservador: só cria quem ainda não existe; nunca altera perfil,
 * situação ou origem de um cadastro existente (um cadastro local com o mesmo login
 * passa para a rede sozinho no primeiro login pela rede).
 */
@Slf4j
@Component
@Order(2)   // depois do admin local e dos usuários de Compras
@RequiredArgsConstructor
public class UsuariosRedeSeeder implements CommandLineRunner {

    private final AdProperties ad;
    private final UsuarioRepository usuarioRepository;

    @Override
    public void run(String... args) {
        if (!ad.habilitado()) {
            return;
        }
        for (String login : ad.administradores()) {
            if (usuarioRepository.existsByUsernameIgnoreCase(login)) {
                continue;
            }
            usuarioRepository.save(Usuario.builder()
                    .nome(login)
                    .username(login)
                    .senhaHash(UsuarioService.SENHA_DA_REDE)
                    .origem(OrigemUsuario.REDE)
                    .perfil(PerfilUsuario.ADMIN)
                    .ativo(true)
                    .build());
            log.info("Administrador da rede liberado (login: {}, perfil ADMIN, senha do AD).", login);
        }
    }
}
