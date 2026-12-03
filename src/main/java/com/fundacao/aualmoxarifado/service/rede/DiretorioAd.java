package com.fundacao.aualmoxarifado.service.rede;

import com.fundacao.aualmoxarifado.config.AdProperties;
import com.unboundid.ldap.sdk.FailoverServerSet;
import com.unboundid.ldap.sdk.Filter;
import com.unboundid.ldap.sdk.LDAPConnection;
import com.unboundid.ldap.sdk.LDAPConnectionOptions;
import com.unboundid.ldap.sdk.LDAPException;
import com.unboundid.ldap.sdk.LDAPURL;
import com.unboundid.ldap.sdk.ResultCode;
import com.unboundid.ldap.sdk.SearchRequest;
import com.unboundid.ldap.sdk.SearchResultEntry;
import com.unboundid.ldap.sdk.SearchScope;
import com.unboundid.ldap.sdk.ServerSet;
import com.unboundid.ldap.sdk.SimpleBindRequest;
import com.unboundid.util.ssl.JVMDefaultTrustManager;
import com.unboundid.util.ssl.PEMFileTrustManager;
import com.unboundid.util.ssl.SSLUtil;
import com.unboundid.util.ssl.TrustAllTrustManager;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.net.SocketFactory;
import javax.net.ssl.TrustManager;
import java.io.File;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Conferência de usuário e senha no Active Directory da Fundação (Samba AD,
 * domínio FPTO.LOCAL). A senha nunca é guardada: ela só é usada num bind LDAP
 * feito em nome da própria pessoa.
 *
 * <p>Dois modos, conforme {@link AdProperties#temContaDeServico()}:</p>
 * <ul>
 *   <li><b>Com conta de serviço</b>: a conta de serviço acha o usuário pelo
 *       {@code sAMAccountName} e a senha é conferida com um bind no DN dele.</li>
 *   <li><b>Sem conta de serviço</b>: bind direto com {@code login@dominio}; depois a
 *       própria pessoa lê o seu nome no diretório.</li>
 * </ul>
 *
 * <p>Toda operação abre e fecha a própria conexão: o volume é pequeno e assim não
 * há conexão presa quando o AD reinicia.</p>
 */
@Slf4j
@Component
public class DiretorioAd {

    private static final String[] ATRIBUTOS_CONTA = {"sAMAccountName", "displayName", "cn", "mail", "userAccountControl"};
    private static final int CONTA_DESATIVADA = 0x2;

    private final AdProperties props;
    private volatile ServerSet servidores;

    public DiretorioAd(AdProperties props) {
        this.props = props;
    }

    /** Conta de usuário conferida no AD ({@code dn} nulo quando não foi possível ler o cadastro). */
    public record ContaAd(String dn, String login, String nome, String email, boolean ativa) {}

    /** O AD não respondeu, está mal configurado ou recusou a conta de serviço. */
    public static class DiretorioIndisponivelException extends RuntimeException {
        public DiretorioIndisponivelException(String mensagem, Throwable causa) { super(mensagem, causa); }
    }

    public boolean habilitado() {
        return props.habilitado();
    }

    public AdProperties config() {
        return props;
    }

    /**
     * Normaliza o que a pessoa digitou ({@code joao}, {@code FPTO\joao}, {@code joao@fpto.local})
     * para o {@code sAMAccountName} em minúsculas. Nulo quando não é um login de rede
     * válido (ex.: e-mail de outro domínio).
     */
    public String normalizarLogin(String digitado) {
        if (digitado == null) return null;
        String l = digitado.trim().toLowerCase(Locale.ROOT);
        int barra = l.lastIndexOf('\\');
        if (barra >= 0) l = l.substring(barra + 1);
        int arroba = l.indexOf('@');
        if (arroba >= 0) {
            String dominio = l.substring(arroba + 1);
            if (!vazio(props.dominio()) && !dominio.equalsIgnoreCase(props.dominio().trim())) return null;
            l = l.substring(0, arroba);
        }
        return l.matches("[a-z0-9._-]{1,40}") ? l : null;
    }

    /**
     * Confere usuário e senha no AD.
     *
     * @return vazio quando a conta não existe, está desativada no AD ou a senha não confere
     * @throws DiretorioIndisponivelException quando o AD não responde ou está mal configurado
     */
    public Optional<ContaAd> autenticar(String login, String senha) {
        // Bind simples com senha vazia é um bind ANÔNIMO e "dá certo": nunca aceitar.
        if (login == null || senha == null || senha.isEmpty()) return Optional.empty();
        return props.temContaDeServico() ? autenticarPelaContaDeServico(login, senha) : autenticarDireto(login, senha);
    }

    /** Testa a conexão (e a conta de serviço, quando houver). */
    public void testarConexao() {
        try (LDAPConnection c = props.temContaDeServico() ? conectarComoServico() : servidores().getConnection()) {
            c.getRootDSE();
        } catch (LDAPException e) {
            throw indisponivel("conectar", e);
        }
    }

    // =========================================================================
    // internos
    // =========================================================================

    private Optional<ContaAd> autenticarPelaContaDeServico(String login, String senha) {
        try (LDAPConnection c = conectarComoServico()) {
            Optional<ContaAd> conta = buscar(c, login);
            if (conta.isEmpty() || !conta.get().ativa()) return Optional.empty();
            if (!bindConfere(conta.get().dn(), senha)) return Optional.empty();
            return conta;
        }
    }

    private Optional<ContaAd> autenticarDireto(String login, String senha) {
        String identidade = props.formatoBindDireto()
                .replace("{login}", login)
                .replace("{dominio}", props.dominio() == null ? "" : props.dominio().trim());
        LDAPConnection c;
        try {
            c = servidores().getConnection();
        } catch (LDAPException e) {
            throw indisponivel("conectar", e);
        }
        try (c) {
            try {
                c.bind(new SimpleBindRequest(identidade, senha));
            } catch (LDAPException e) {
                if (e.getResultCode() == ResultCode.INVALID_CREDENTIALS) return Optional.empty();
                throw indisponivel("conferir a senha", e);
            }
            // Senha conferida. O nome completo é só um complemento: se a leitura
            // do próprio cadastro falhar, o login vale do mesmo jeito.
            Optional<ContaAd> conta;
            try {
                conta = buscar(c, login);
            } catch (DiretorioIndisponivelException e) {
                log.debug("Login pela rede: não foi possível ler o cadastro de {} no AD ({})", login, e.getMessage());
                conta = Optional.empty();
            }
            if (conta.isPresent() && !conta.get().ativa()) return Optional.empty();
            return Optional.of(conta.orElseGet(() -> new ContaAd(null, login, null, null, true)));
        }
    }

    private boolean bindConfere(String dn, String senha) {
        try (LDAPConnection doUsuario = servidores().getConnection()) {
            doUsuario.bind(new SimpleBindRequest(dn, senha));
            return true;
        } catch (LDAPException e) {
            if (e.getResultCode() == ResultCode.INVALID_CREDENTIALS) return false;
            throw indisponivel("conferir a senha", e);
        }
    }

    private Optional<ContaAd> buscar(LDAPConnection c, String login) {
        SearchRequest req = new SearchRequest(props.base(), SearchScope.SUB,
                Filter.createANDFilter(
                        Filter.createEqualityFilter("objectClass", "user"),
                        Filter.createNOTFilter(Filter.createEqualityFilter("objectClass", "computer")),
                        Filter.createEqualityFilter("sAMAccountName", login)),
                ATRIBUTOS_CONTA);
        req.setSizeLimit(2);
        try {
            return c.search(req).getSearchEntries().stream().map(DiretorioAd::conta).filter(Objects::nonNull).findFirst();
        } catch (LDAPException e) {
            throw indisponivel("buscar o usuário", e);
        }
    }

    private static ContaAd conta(SearchResultEntry e) {
        String login = e.getAttributeValue("sAMAccountName");
        if (login == null) return null;
        String nome = Optional.ofNullable(e.getAttributeValue("displayName"))
                .or(() -> Optional.ofNullable(e.getAttributeValue("cn"))).orElse(null);
        Integer uac = e.getAttributeValueAsInteger("userAccountControl");
        boolean ativa = uac == null || (uac & CONTA_DESATIVADA) == 0;
        return new ContaAd(e.getDN(), login.toLowerCase(Locale.ROOT), nome, e.getAttributeValue("mail"), ativa);
    }

    private LDAPConnection conectarComoServico() {
        LDAPConnection c = null;
        try {
            c = servidores().getConnection();
            c.bind(props.usuarioServico(), props.senhaServico());
            return c;
        } catch (LDAPException e) {
            if (c != null) c.close();
            if (e.getResultCode() == ResultCode.INVALID_CREDENTIALS) {
                throw new DiretorioIndisponivelException("O AD recusou a conta de serviço (AD_USUARIO_SERVICO / AD_SENHA_SERVICO).", e);
            }
            throw indisponivel("conectar", e);
        }
    }

    private ServerSet servidores() {
        ServerSet s = servidores;
        if (s != null) return s;
        synchronized (this) {
            if (servidores == null) servidores = montarServidores();
            return servidores;
        }
    }

    private ServerSet montarServidores() {
        if (props.urls().isEmpty()) throw new DiretorioIndisponivelException("Nenhum servidor do AD configurado (AD_URLS).", null);
        List<String> hosts = new ArrayList<>();
        List<Integer> portas = new ArrayList<>();
        Boolean seguro = null;
        for (String u : props.urls()) {
            try {
                LDAPURL url = new LDAPURL(u);
                boolean ldaps = "ldaps".equalsIgnoreCase(url.getScheme());
                if (seguro != null && seguro != ldaps) {
                    throw new DiretorioIndisponivelException("AD_URLS mistura ldap:// e ldaps://; use um só.", null);
                }
                seguro = ldaps;
                hosts.add(url.getHost());
                portas.add(url.getPort());
            } catch (LDAPException e) {
                throw new DiretorioIndisponivelException("URL do AD inválida: " + u, e);
            }
        }
        LDAPConnectionOptions opcoes = new LDAPConnectionOptions();
        opcoes.setConnectTimeoutMillis(props.timeoutMs());
        opcoes.setResponseTimeoutMillis(props.timeoutMs());
        SocketFactory fabrica = Boolean.TRUE.equals(seguro) ? fabricaTls() : SocketFactory.getDefault();
        if (!Boolean.TRUE.equals(seguro)) {
            log.warn("Login pela rede usando LDAP sem TLS ({}): as senhas trafegam abertas. Use ldaps:// em produção.", props.urls());
        }
        return new FailoverServerSet(hosts.toArray(String[]::new),
                portas.stream().mapToInt(Integer::intValue).toArray(), fabrica, opcoes);
    }

    private SocketFactory fabricaTls() {
        try {
            TrustManager confianca;
            if (props.confiarEmQualquerCertificado()) {
                log.warn("AD_CONFIAR_EM_QUALQUER_CERTIFICADO ligado: o certificado do AD NÃO é verificado. Só para testes.");
                confianca = new TrustAllTrustManager();
            } else if (!vazio(props.certificadoCa())) {
                File pem = new File(props.certificadoCa().trim());
                if (!pem.isFile()) {
                    throw new DiretorioIndisponivelException("Certificado do AD não encontrado: " + pem.getAbsolutePath()
                            + " (AD_CERTIFICADO_CA).", null);
                }
                confianca = new PEMFileTrustManager(pem);
            } else {
                confianca = JVMDefaultTrustManager.getInstance();
            }
            return new SSLUtil(confianca).createSSLSocketFactory();
        } catch (GeneralSecurityException e) {
            throw new DiretorioIndisponivelException("Não foi possível preparar o TLS do AD: " + e.getMessage(), e);
        }
    }

    private static DiretorioIndisponivelException indisponivel(String acao, LDAPException e) {
        return new DiretorioIndisponivelException(
                "Não foi possível " + acao + " no AD (" + e.getResultCode().getName() + ").", e);
    }

    private static boolean vazio(String s) {
        return s == null || s.isBlank();
    }
}
