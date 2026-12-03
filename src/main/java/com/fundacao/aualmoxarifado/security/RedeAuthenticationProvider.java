package com.fundacao.aualmoxarifado.security;

import com.fundacao.aualmoxarifado.domain.OrigemUsuario;
import com.fundacao.aualmoxarifado.domain.Usuario;
import com.fundacao.aualmoxarifado.repository.UsuarioRepository;
import com.fundacao.aualmoxarifado.service.UsuarioService;
import com.fundacao.aualmoxarifado.service.rede.DiretorioAd;
import com.fundacao.aualmoxarifado.service.rede.DiretorioAd.ContaAd;
import com.fundacao.aualmoxarifado.service.rede.DiretorioAd.DiretorioIndisponivelException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Optional;

/**
 * Login com o usuário e a senha da rede da Fundação (AD FPTO.LOCAL). Vale para o
 * formulário web e para o HTTP Basic do app.
 *
 * <p>Fica antes do login local no {@code ProviderManager}:</p>
 * <ul>
 *   <li>AD desligado, login que não é de rede ou conta "somente local" (admin de
 *       emergência) → passa para o login local.</li>
 *   <li>Senha conferida no AD → o cadastro do Almoxarifado decide: conta liberada
 *       entra com o perfil dela; conta ainda não liberada é recusada com aviso próprio.</li>
 *   <li>Senha recusada → conta LOCAL ainda tenta a senha do sistema; conta da rede é recusada.</li>
 *   <li>AD fora do ar → conta LOCAL entra pela senha do sistema; as demais recebem
 *       "rede indisponível".</li>
 * </ul>
 */
@Slf4j
public class RedeAuthenticationProvider implements AuthenticationProvider {

    private final DiretorioAd diretorio;
    private final UsuarioService usuarioService;
    private final UsuarioRepository usuarioRepository;

    public RedeAuthenticationProvider(DiretorioAd diretorio, UsuarioService usuarioService,
                                      UsuarioRepository usuarioRepository) {
        this.diretorio = diretorio;
        this.usuarioService = usuarioService;
        this.usuarioRepository = usuarioRepository;
    }

    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        if (!diretorio.habilitado()) return null;
        String login = diretorio.normalizarLogin(authentication.getName());
        if (login == null || diretorio.config().somenteLocal().contains(login)) return null;

        Object credencial = authentication.getCredentials();
        String senha = credencial == null ? "" : credencial.toString();

        Usuario local = usuarioRepository.findByUsernameIgnoreCase(login).orElse(null);
        boolean contaLocal = local != null && local.getOrigem() != OrigemUsuario.REDE;

        Optional<ContaAd> conta;
        try {
            conta = diretorio.autenticar(login, senha);
        } catch (DiretorioIndisponivelException e) {
            if (contaLocal) return null;
            log.warn("Login pela rede indisponível para {}: {}", login, e.getMessage());
            throw new InternalAuthenticationServiceException(e.getMessage(), e);
        }
        if (conta.isEmpty()) {
            if (contaLocal) return null;
            throw new BadCredentialsException("Usuário ou senha inválidos.");
        }

        // Lança ContaNaoLiberadaException quando a pessoa tem conta na rede mas
        // ainda não foi liberada no Almoxarifado.
        Usuario usuario = usuarioService.registrarLoginDaRede(conta.get());
        if (!Boolean.TRUE.equals(usuario.getAtivo())) {
            throw new DisabledException("Usuário desativado no Almoxarifado.");
        }
        UserDetails principal = User.builder()
                .username(usuario.getUsername())
                .password("")
                .authorities(usuario.getPerfil().getAuthority())
                .build();
        log.debug("Login pela rede: {} ({})", usuario.getUsername(), usuario.getPerfil());
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication);
    }
}
