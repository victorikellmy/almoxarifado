package com.fundacao.aualmoxarifado;

import com.fundacao.aualmoxarifado.config.AdProperties;
import com.fundacao.aualmoxarifado.domain.OrigemUsuario;
import com.fundacao.aualmoxarifado.domain.PerfilUsuario;
import com.fundacao.aualmoxarifado.domain.Usuario;
import com.fundacao.aualmoxarifado.dto.request.TrocarSenhaRequest;
import com.fundacao.aualmoxarifado.repository.UsuarioRepository;
import com.fundacao.aualmoxarifado.security.RedeAuthenticationProvider;
import com.fundacao.aualmoxarifado.service.UsuarioService;
import com.fundacao.aualmoxarifado.service.rede.DiretorioAd;
import com.fundacao.aualmoxarifado.service.rede.DiretorioAd.DiretorioIndisponivelException;
import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;
import com.unboundid.ldap.listener.InMemoryListenerConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Login com usuário e senha da rede (AD FPTO.LOCAL), contra um servidor LDAP em
 * memória com entradas no formato do Active Directory.
 *
 * O AD só confere a senha; quem entra e com qual perfil é o cadastro do Almoxarifado:
 * victorikellmy vem liberado como ADMIN (app.ad.administradores) e os demais só
 * entram depois de cadastrados em Usuários com "Senha da rede".
 */
@SpringBootTest(properties = {
        "spring.profiles.active=test",
        // Banco próprio: este contexto tem propriedades diferentes dos outros testes.
        "spring.datasource.url=jdbc:h2:mem:almoxarifado-rede;DB_CLOSE_DELAY=-1",
        "app.ad.habilitado=true",
        "app.ad.dominio=fpto.local",
        "app.ad.base=DC=fpto,DC=local",
        "app.ad.usuario-servico=CN=svc-almoxarifado,CN=Users,DC=fpto,DC=local",
        "app.ad.senha-servico=senha-do-servico",
        "app.ad.administradores=victorikellmy",
        "app.ad.somente-local=admin"
})
class LoginRedeFluxoTest {

    static final String SENHA_VICTOR = "SenhaDaRede#1";
    static final String SENHA_JOANA = "OutraSenha#2";
    static final String SENHA_DELVA = "SenhaDelva#3";

    static InMemoryDirectoryServer ad;

    @DynamicPropertySource
    static void servidorAd(DynamicPropertyRegistry registry) throws Exception {
        InMemoryDirectoryServerConfig cfg = new InMemoryDirectoryServerConfig("DC=fpto,DC=local");
        cfg.setSchema(null);   // atributos do AD (sAMAccountName, userAccountControl) fora do schema padrão
        cfg.setListenerConfigs(InMemoryListenerConfig.createLDAPConfig("ad", 0));
        cfg.addAdditionalBindCredentials("CN=svc-almoxarifado,CN=Users,DC=fpto,DC=local", "senha-do-servico");
        ad = new InMemoryDirectoryServer(cfg);
        ad.add("dn: DC=fpto,DC=local", "objectClass: top", "objectClass: domain", "dc: fpto");
        ad.add("dn: CN=Users,DC=fpto,DC=local", "objectClass: top", "objectClass: container", "cn: Users");
        pessoa("Victor Ikellmy", "victorikellmy", SENHA_VICTOR, 512);
        pessoa("joana.souza", "joana.souza", SENHA_JOANA, 512);          // CN = login: usada no bind direto
        pessoa("Delva Maria", "delva.maria", SENHA_DELVA, 512);
        pessoa("Conta Desativada", "ex.funcionario", "Qualquer#4", 514); // 0x2 = desativada no AD
        ad.startListening();
        registry.add("app.ad.urls", () -> "ldap://localhost:" + ad.getListenPort());
    }

    static void pessoa(String cn, String login, String senha, int uac) throws Exception {
        ad.add("dn: CN=" + cn + ",CN=Users,DC=fpto,DC=local",
                "objectClass: top", "objectClass: person", "objectClass: user",
                "cn: " + cn, "displayName: " + cn, "sAMAccountName: " + login,
                "userAccountControl: " + uac, "userPassword: " + senha);
    }

    @AfterAll
    static void desligar() {
        if (ad != null) ad.shutDown(true);
    }

    @Autowired WebApplicationContext contexto;
    @Autowired UsuarioRepository usuarioRepository;
    @Autowired UsuarioService usuarioService;
    @Autowired PasswordEncoder passwordEncoder;

    MockMvc mvc;

    @BeforeEach
    void preparar() {
        mvc = MockMvcBuilders.webAppContextSetup(contexto)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @Test
    void administradorDaRedeVemLiberadoEEntraComASenhaDoWindows() throws Exception {
        // O seeder já criou o cadastro no boot (aparece em Usuários antes do 1º login).
        Usuario antes = usuarioRepository.findByUsernameIgnoreCase("victorikellmy").orElseThrow();
        assertThat(antes.getPerfil()).isEqualTo(PerfilUsuario.ADMIN);
        assertThat(antes.getOrigem()).isEqualTo(OrigemUsuario.REDE);

        mvc.perform(formLogin("/login").user("victorikellmy").password(SENHA_VICTOR))
                .andExpect(authenticated().withUsername("victorikellmy").withRoles("ADMIN"))
                .andExpect(redirectedUrl("/"));

        // Formatos do Windows também valem.
        mvc.perform(formLogin("/login").user("FPTO\\VictorIkellmy").password(SENHA_VICTOR))
                .andExpect(authenticated().withUsername("victorikellmy"));
        mvc.perform(formLogin("/login").user("victorikellmy@fpto.local").password(SENHA_VICTOR))
                .andExpect(authenticated().withUsername("victorikellmy"));

        // Nome completo veio do AD; nenhuma senha foi guardada.
        Usuario depois = usuarioRepository.findByUsernameIgnoreCase("victorikellmy").orElseThrow();
        assertThat(depois.getNome()).isEqualTo("Victor Ikellmy");
        assertThat(depois.getSenhaHash()).isEqualTo(UsuarioService.SENHA_DA_REDE);
    }

    @Test
    void senhaErradaOuContaDesativadaNoAdNaoEntra() throws Exception {
        mvc.perform(formLogin("/login").user("victorikellmy").password("senha-errada"))
                .andExpect(unauthenticated())
                .andExpect(redirectedUrl("/login?erro"));
        // Senha vazia seria um bind anônimo no LDAP: nunca pode autenticar.
        mvc.perform(formLogin("/login").user("victorikellmy").password(""))
                .andExpect(unauthenticated());
        mvc.perform(formLogin("/login").user("ex.funcionario").password("Qualquer#4"))
                .andExpect(unauthenticated())
                .andExpect(redirectedUrl("/login?erro"));
    }

    @Test
    void contaDaRedeSoEntraDepoisDeLiberadaEmUsuarios() throws Exception {
        // Senha certa, mas ninguém liberou a pessoa no Almoxarifado.
        mvc.perform(formLogin("/login").user("joana.souza").password(SENHA_JOANA))
                .andExpect(unauthenticated())
                .andExpect(redirectedUrl("/login?naoLiberado"));
        assertThat(usuarioRepository.existsByUsernameIgnoreCase("joana.souza")).isFalse();

        // Administrador cadastra com "Senha da rede": sem senha no sistema.
        usuarioService.salvar(Usuario.builder().nome("Joana Souza").username("Joana.Souza")
                .origem(OrigemUsuario.REDE).perfil(PerfilUsuario.PADRAO).build(), null);

        mvc.perform(formLogin("/login").user("joana.souza").password(SENHA_JOANA))
                .andExpect(authenticated().withUsername("joana.souza").withRoles("PADRAO"));

        // Desativada só no Almoxarifado: não entra, mesmo ativa na rede.
        Usuario joana = usuarioRepository.findByUsernameIgnoreCase("joana.souza").orElseThrow();
        usuarioService.alternarAtivo(joana.getId(), "victorikellmy");
        mvc.perform(formLogin("/login").user("joana.souza").password(SENHA_JOANA))
                .andExpect(unauthenticated());

        // A senha de conta da rede não é trocada pelo sistema.
        assertThatThrownBy(() -> usuarioService.trocarSenha("joana.souza",
                new TrocarSenhaRequest(SENHA_JOANA, "NovaSenha#9", "NovaSenha#9")))
                .hasMessageContaining("senha da rede");
    }

    @Test
    void cadastroLocalComMesmoLoginPassaAUsarASenhaDaRede() throws Exception {
        // delva.maria nasce LOCAL (UsuariosComprasSeeder), com a senha inicial do sistema.
        Usuario antes = usuarioRepository.findByUsernameIgnoreCase("delva.maria").orElseThrow();
        assertThat(antes.getOrigem()).isEqualTo(OrigemUsuario.LOCAL);

        mvc.perform(formLogin("/login").user("delva.maria").password(SENHA_DELVA))
                .andExpect(authenticated().withUsername("delva.maria").withRoles("COMPRAS"));

        Usuario depois = usuarioRepository.findByUsernameIgnoreCase("delva.maria").orElseThrow();
        assertThat(depois.getOrigem()).isEqualTo(OrigemUsuario.REDE);
        assertThat(depois.getPerfil()).isEqualTo(PerfilUsuario.COMPRAS);
        assertThat(depois.getNome()).isEqualTo("Delva Maria A. Rodrigues");   // nome já cadastrado é mantido

        // A senha antiga do sistema deixou de valer.
        mvc.perform(formLogin("/login").user("delva.maria").password("Famsaudepm."))
                .andExpect(unauthenticated());
    }

    @Test
    void adminLocalDeEmergenciaContinuaEntrandoPelaSenhaDoSistema() throws Exception {
        mvc.perform(formLogin("/login").user("admin").password("Famsaudepm."))
                .andExpect(authenticated().withUsername("admin").withRoles("ADMIN"));
        assertThat(usuarioRepository.findByUsernameIgnoreCase("admin").orElseThrow().getOrigem())
                .isEqualTo(OrigemUsuario.LOCAL);
    }

    @Test
    void apiDoAppAceitaASenhaDaRedeNoBasic() throws Exception {
        mvc.perform(get("/api/me").with(httpBasic("victorikellmy", SENHA_VICTOR)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/me").with(httpBasic("victorikellmy", "senha-errada")))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").with(httpBasic("joana.inexistente", "x")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void semContaDeServicoASenhaEConferidaComBindDireto() {
        AdProperties direto = new AdProperties(true, List.of("ldap://localhost:" + ad.getListenPort()),
                "fpto.local", "DC=fpto,DC=local", null, null,
                "CN={login},CN=Users,DC=fpto,DC=local",   // no AD real o padrão é {login}@{dominio}
                null, false, 3000, List.of(), List.of());
        DiretorioAd diretorio = new DiretorioAd(direto);

        assertThat(diretorio.autenticar("joana.souza", SENHA_JOANA)).hasValueSatisfying(c -> {
            assertThat(c.login()).isEqualTo("joana.souza");
            assertThat(c.nome()).isEqualTo("joana.souza");
        });
        assertThat(diretorio.autenticar("joana.souza", "senha-errada")).isEmpty();
        assertThat(diretorio.autenticar("joana.souza", "")).isEmpty();

        assertThat(diretorio.normalizarLogin("  FPTO\\Joana.Souza ")).isEqualTo("joana.souza");
        assertThat(diretorio.normalizarLogin("joana.souza@fpto.local")).isEqualTo("joana.souza");
        assertThat(diretorio.normalizarLogin("joana@gmail.com")).isNull();
        assertThat(diretorio.normalizarLogin("joana souza")).isNull();
    }

    @Test
    void comOAdForaDoArContaDaRedeRecebeAvisoEContaLocalSegueParaASenhaDoSistema() {
        AdProperties foraDoAr = new AdProperties(true, List.of("ldap://localhost:1"),
                "fpto.local", "DC=fpto,DC=local", null, null, null, null, false, 800, List.of(), List.of("admin"));
        DiretorioAd diretorio = new DiretorioAd(foraDoAr);
        assertThatThrownBy(() -> diretorio.autenticar("victorikellmy", SENHA_VICTOR))
                .isInstanceOf(DiretorioIndisponivelException.class);

        RedeAuthenticationProvider provider = new RedeAuthenticationProvider(diretorio, usuarioService, usuarioRepository);
        // Conta da rede: não dá para conferir a senha.
        assertThatThrownBy(() -> provider.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated("victorikellmy", SENHA_VICTOR)))
                .isInstanceOf(InternalAuthenticationServiceException.class);
        // Conta local: o provedor da rede sai da frente (null) e o login local decide.
        Usuario local = usuarioRepository.save(Usuario.builder().nome("Local Teste").username("local.teste")
                .senhaHash(passwordEncoder.encode("SenhaLocal#5")).perfil(PerfilUsuario.PADRAO).build());
        assertThat(provider.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(local.getUsername(), "SenhaLocal#5"))).isNull();
        // Conta "somente local" nem consulta o AD.
        assertThat(provider.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated("admin", "Famsaudepm."))).isNull();
    }
}
