package com.fundacao.aualmoxarifado.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Locale;

/**
 * Login pela rede da Fundação: Active Directory (Samba AD) do domínio FPTO.LOCAL,
 * na VM 192.168.13.40 — o mesmo diretório usado pelo Gerenciador Patrimonial.
 *
 * <p>Com {@code habilitado=false} (padrão) nada muda: só existem as contas locais.
 * Ligado, a pessoa entra com o mesmo usuário e senha do Windows. O AD só confere a
 * senha; QUEM pode entrar e com qual perfil continua sendo decidido no cadastro de
 * usuários do Almoxarifado (conta com origem "Rede").</p>
 *
 * @param habilitado                   liga o login pelo AD
 * @param urls                         servidores em ordem de preferência, todos ldaps:// ou todos ldap://
 * @param dominio                      nome DNS do domínio (fpto.local); aceito como sufixo/prefixo no login
 * @param base                         DN base das buscas de usuários (DC=fpto,DC=local)
 * @param usuarioServico               opcional: conta que localiza o usuário antes de conferir a senha.
 *                                     Vazio = a senha é conferida com um bind direto da própria pessoa
 * @param senhaServico                 senha da conta de serviço
 * @param formatoBindDireto            identidade usada no bind direto ({login} e {dominio} são substituídos)
 * @param certificadoCa                PEM da CA do AD (no Samba: /var/lib/samba/private/tls/ca.pem) ou o
 *                                     próprio certificado do servidor; vazio = truststore da JVM
 * @param confiarEmQualquerCertificado só para testes de bancada: aceita qualquer certificado TLS
 * @param timeoutMs                    tempo máximo de conexão e de resposta do AD
 * @param administradores              logins da rede liberados como ADMINISTRADOR sem cadastro prévio
 * @param somenteLocal                 logins que nunca usam o AD (conta de emergência)
 */
@ConfigurationProperties(prefix = "app.ad")
public record AdProperties(
        boolean habilitado,
        List<String> urls,
        String dominio,
        String base,
        String usuarioServico,
        String senhaServico,
        String formatoBindDireto,
        String certificadoCa,
        boolean confiarEmQualquerCertificado,
        Integer timeoutMs,
        List<String> administradores,
        List<String> somenteLocal
) {
    public AdProperties {
        urls = limpar(urls, false);
        administradores = limpar(administradores, true);
        somenteLocal = limpar(somenteLocal, true);
        formatoBindDireto = formatoBindDireto == null || formatoBindDireto.isBlank()
                ? "{login}@{dominio}" : formatoBindDireto.trim();
        timeoutMs = timeoutMs == null || timeoutMs <= 0 ? 5000 : timeoutMs;
    }

    public boolean temContaDeServico() {
        return usuarioServico != null && !usuarioServico.isBlank()
                && senhaServico != null && !senhaServico.isBlank();
    }

    private static List<String> limpar(List<String> valores, boolean minusculas) {
        if (valores == null) return List.of();
        return valores.stream()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> minusculas ? s.toLowerCase(Locale.ROOT) : s)
                .toList();
    }
}
