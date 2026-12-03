package com.fundacao.aualmoxarifado.security;

import org.springframework.security.authentication.AccountStatusException;

/**
 * A senha da rede conferiu, mas a pessoa ainda não foi liberada no Almoxarifado
 * (não há cadastro com o login dela). É uma {@link AccountStatusException} de
 * propósito: o {@code ProviderManager} interrompe a cadeia e não tenta a senha local.
 */
public class ContaNaoLiberadaException extends AccountStatusException {

    public ContaNaoLiberadaException(String login) {
        super("A conta de rede \"" + login + "\" ainda não foi liberada no Almoxarifado.");
    }
}
