package com.fundacao.aualmoxarifado.domain;

/**
 * De onde vem a senha do usuário.
 *
 * <ul>
 *   <li>{@link #LOCAL} — senha própria do Almoxarifado (hash BCrypt em {@code senha_hash}).</li>
 *   <li>{@link #REDE} — usuário e senha da rede da Fundação (AD FPTO.LOCAL); o sistema
 *       não guarda senha e ela é trocada no Windows.</li>
 * </ul>
 */
public enum OrigemUsuario {
    LOCAL("Local"),
    REDE("Rede (AD)");

    private final String rotulo;

    OrigemUsuario(String rotulo) {
        this.rotulo = rotulo;
    }

    public String getRotulo() {
        return rotulo;
    }
}
