# Login pela rede da Fundação (Active Directory FPTO.LOCAL)

O Almoxarifado aceita o **mesmo usuário e senha da rede** (o login do Windows) do domínio
**FPTO.LOCAL**, cujo controlador é o Samba AD na VM **192.168.13.40** (`dc01.fpto.local`).
É o mesmo diretório usado pelo Gerenciador Patrimonial.

## Como funciona

O AD **só confere a senha**. Quem pode entrar, e com qual perfil, continua sendo decidido no
cadastro de **Usuários** do Almoxarifado.

| Situação | O que acontece |
|---|---|
| Login listado em `AD_ADMINISTRADORES` (padrão: `victorikellmy`) | Já vem cadastrado como **Administrador** com senha da rede. Entra direto. |
| Pessoa com conta na rede, ainda sem cadastro no Almoxarifado | A senha confere, mas o acesso é recusado com o aviso "acesso ainda não foi liberado". |
| Administrador cadastra a pessoa em **Usuários › Novo** com "Senha da rede (AD)" | Informe o mesmo login da rede e o perfil. Não há senha no sistema. A pessoa entra com a senha do Windows. |
| Cadastro local antigo com o mesmo login da rede | No primeiro login com a senha da rede ele passa a ser conta da rede, mantendo o perfil. A senha antiga do sistema deixa de valer. |
| Conta desativada no AD | Não entra. |
| Pessoa desativada só no Almoxarifado (Usuários › desativar) | Não entra, mesmo ativa na rede. |
| AD fora do ar | Contas da rede recebem "não foi possível conferir a senha na rede"; **contas locais** continuam entrando pela senha do sistema. |
| Login listado em `AD_SOMENTE_LOCAL` (padrão: `admin`) | Nunca consulta o AD. É a conta de emergência: mantenha-a com uma senha forte. |

O login aceita `joao.silva`, `FPTO\joao.silva` ou `joao.silva@fpto.local`. Vale para o site e
para o app (HTTP Basic). A senha de conta da rede é trocada no Windows (Ctrl+Alt+Del, Alterar
uma senha); a tela "Alterar senha" do sistema avisa isso.

O sistema **não guarda** a senha da rede: ela é usada apenas num bind LDAP em nome da própria
pessoa. No cadastro, a coluna `senha_hash` dessas contas guarda o marcador `{rede}`.

## Configuração (variáveis de ambiente)

| Variável | Padrão | Para que serve |
|---|---|---|
| `AD_HABILITADO` | `false` | `true` liga o login pela rede. |
| `AD_URLS` | `ldaps://192.168.13.40:636` | Servidores, separados por vírgula (todos `ldaps://` ou todos `ldap://`). |
| `AD_DOMINIO` | `fpto.local` | Domínio aceito no login e usado no bind direto. |
| `AD_BASE` | `DC=fpto,DC=local` | Base das buscas de usuários. |
| `AD_CERTIFICADO_CA` | vazio | Caminho do PEM da CA do Samba ou do certificado do servidor. Vazio usa o truststore da JVM (não serve para o certificado autogerado do Samba). |
| `AD_ADMINISTRADORES` | `victorikellmy` | Logins da rede liberados como Administrador sem cadastro prévio. |
| `AD_SOMENTE_LOCAL` | `admin` | Logins que nunca usam o AD. |
| `AD_USUARIO_SERVICO` / `AD_SENHA_SERVICO` | vazio | Opcional. Com conta de serviço, ela localiza o usuário e a senha é conferida no DN dele. Sem ela, o bind é direto com `login@dominio` (suficiente no AD). |
| `AD_TIMEOUT_MS` | `5000` | Tempo máximo de conexão e resposta. |
| `AD_CONFIAR_EM_QUALQUER_CERTIFICADO` | `false` | Só para teste de bancada. Não usar em produção. |

### Certificado do AD

O Samba usa um certificado autogerado, que a JVM não conhece. Duas opções:

1. **CA do Samba** (recomendado em produção, é o que o Patrimônio usa): copie
   `/var/lib/samba/private/tls/ca.pem` da VM 192.168.13.40 para o servidor da aplicação e
   aponte `AD_CERTIFICADO_CA` para ele. Continua valendo quando o certificado do servidor for renovado.
2. **Certificado do servidor**: o arquivo `config/ad-dc01-fpto.pem` deste repositório é o
   certificado atual do `dc01.fpto.local` (válido até 09/08/2028). Serve para teste local;
   precisa ser trocado quando o Samba renovar o certificado.

### Produção (servidor .25, container)

No `.env` do Almoxarifado:

```
AD_HABILITADO=true
AD_CERTIFICADO_CA=/config/ad-ca.pem
AD_ADMINISTRADORES=victorikellmy
```

E monte a pasta com o PEM no container (`./config:/config:ro`), como já é feito no Patrimônio.
O deploy aplica a migration `V7__usuario_origem_rede.sql` sozinho.

## Liberar novas pessoas

1. Entre como administrador.
2. **Usuários › Novo usuário**: nome, **login igual ao da rede**, perfil e, em "Senha de acesso",
   escolha **Senha da rede (AD)**.
3. A pessoa entra com o usuário e a senha do Windows.

Para tirar o acesso, desative o usuário em Usuários (não é preciso mexer no AD).

## Teste

`LoginRedeFluxoTest` sobe um servidor LDAP em memória (UnboundID) com entradas no formato do AD
e cobre: administrador liberado, senha errada, conta desativada no AD, conta não liberada,
liberação pelo cadastro, migração de cadastro local, admin de emergência, Basic da API, bind
direto e AD fora do ar.
