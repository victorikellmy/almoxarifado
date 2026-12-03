package com.fundacao.aualmoxarifado.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Tela de login. O POST de autenticação é processado pelo próprio Spring
 * Security (formLogin) — este controller só serve a página.
 */
@Controller
@lombok.RequiredArgsConstructor
public class LoginController {

    private final com.fundacao.aualmoxarifado.config.AdProperties ad;


    @GetMapping("/login")
    public String login(org.springframework.ui.Model model) {
        // A tela orienta a usar a senha do Windows quando o login pela rede está ligado.
        model.addAttribute("loginPelaRede", ad.habilitado());
        return "login";
    }
}
