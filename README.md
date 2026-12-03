# Almoxarifado FPTO — backend

Sistema de almoxarifado da Fundação Pró-Tocantins (Spring Boot 4, Thymeleaf, PostgreSQL/Flyway).
A interface web fica em `/` e a API REST consumida pelo app Android em `/api/**`.

## Rodando localmente

```bash
.\gradlew.bat bootRun      # perfil dev: H2 em memória + dados de demonstração
.\gradlew.bat test
```

Produção roda em container (`Dockerfile`), com PostgreSQL via variáveis de ambiente
(`DATABASE_URL` ou `DB_HOST`/`DB_NAME`/`DB_USER`/`DB_PASSWORD`) e migrations Flyway em
`src/main/resources/db/migration`.

## API REST (`/api/**`)

- Autenticação **HTTP Basic** com o mesmo usuário/senha da web; sessão stateless.
- Listagens paginadas devolvem `PageResponse` (`content`, `page`, `size`, `totalElements`,
  `totalPages`, `first`, `last`); parâmetros `page` (0-based), `size`, `sort=campo,direcao`.
- Datas `LocalDateTime` em ISO (`2026-10-03T10:15:30`), valores como número, enums pelo nome.
- Erros em `ErroResponse` (`timestamp`, `status`, `erro`, `mensagem`, `path`, `detalhes`):
  400 validação, 401 sem credencial, 403 sem perfil, 404 não encontrado,
  422 regra de negócio, 409 conflito de dados.

| Método | Rota | Perfil | Descrição |
|---|---|---|---|
| GET | `/api/me` | qualquer | Perfil do usuário autenticado: `{ login, nome, perfil }` |
| GET | `/api/setores` | qualquer | Setores para o dropdown |
| GET | `/api/materiais`, `/api/materiais/{id}`, `/api/materiais/sku/{sku}` | qualquer | Catálogo |
| GET | `/api/saidas`, `/api/saidas/{id}` | qualquer | Saídas (listagem/resumo) |
| POST | `/api/saidas` | qualquer | Saída por bipagem — nasce `ENTREGUE` com baixa imediata (header `Idempotency-Key` opcional) |
| GET | `/api/movimentacoes` | qualquer | Listagem paginada com filtros `tipo`, `status`, `materialId`, `setorId`, `inicio`, `fim` |
| GET | `/api/movimentacoes/{id}` | qualquer | Detalhe com `observacao`, auditoria (`criadoPor/Em`, `atualizadoPor/Em`) e `itens[]` |
| POST | `/api/movimentacoes/{id}/status` | **ADMIN** | Aprovar / entregar / rejeitar uma saída (ver regras abaixo) |
| GET | `/api/compras` | qualquer | Compras paginadas, filtro opcional `status` (`AGUARDANDO_COMPRA`, `COMPRA_REALIZADA`, `CANCELADA`) |
| GET | `/api/compras/{id}` | qualquer | Detalhe com `itens[]` (`materialNome`, `descricao`, `grupo`, `subgrupo`, `codigoSku`), `anexos[]` (metadados) e dados do documento de origem |
| GET | `/api/relatorios/*` | qualquer | Relatórios JSON e exportações CSV/XLSX/PDF |
| GET | `/api/auditoria/**` | **ADMIN** | Trilha de auditoria |
| POST | `/api/importacao/materiais` | **ADMIN** | Importação de planilha |

### `POST /api/movimentacoes/{id}/status`

Corpo: `{ "status": "APROVADO" | "ENTREGUE" | "REJEITADO", "motivo": "texto (obrigatório ao rejeitar, 3–255)" }`.
Resposta 200: o detalhe atualizado (mesmo shape de `GET /api/movimentacoes/{id}`).

| De | Para permitido |
|---|---|
| `PENDENTE_APROVACAO` | `APROVADO`, `ENTREGUE`, `REJEITADO` |
| `APROVADO` | `ENTREGUE`, `REJEITADO` (devolve as quantidades ao estoque) |
| `ENTREGUE`, `REJEITADO` | nenhuma (422 com mensagem clara) |

Só movimentações do tipo `SAIDA` têm status alterável. O estoque é debitado na primeira passagem
`PENDENTE_APROVACAO → APROVADO/ENTREGUE`. A rejeição grava `observacao = "Rejeitada: <motivo>"`
preservando o texto anterior. As mesmas regras valem para a tela web.

### Exemplos

```bash
curl -u USUARIO:SENHA https://almoxarifado.fasaudefpto.com.br/api/me
curl -u USUARIO:SENHA "https://almoxarifado.fasaudefpto.com.br/api/compras?status=AGUARDANDO_COMPRA&size=5"
curl -u USUARIO:SENHA -X POST -H "Content-Type: application/json" \
     -d '{"status":"REJEITADO","motivo":"material vencido"}' \
     https://almoxarifado.fasaudefpto.com.br/api/movimentacoes/12/status
```

## Setores por organização (FPTO x FA-Saúde)

Cada setor pertence a uma organização (`FPTO` ou `FA_SAUDE`); as duas podem ter setores homônimos
(ex.: Financeiro), diferenciados pelo badge e pelo nome completo ("Financeiro — FA-Saúde") nas listas,
selects e na API (`/api/setores` passou a devolver `organizacao` e `nomeCompleto`). Os setores são
cadastrados sem pessoas (responsável opcional). A migration V5 carrega os 13 setores da FPTO e os 9 do
FA-Saúde, espelhando os grupos de rede do servidor de arquivos.

## Login pela rede (AD FPTO.LOCAL)

Com `AD_HABILITADO=true` o login (site e Basic da API) aceita o usuário e a senha da rede da
Fundação, conferidos no Samba AD `dc01.fpto.local` (192.168.13.40, LDAPS). O AD só confere a
senha: quem entra e com qual perfil é o cadastro de **Usuários** (conta com "Senha da rede").
`victorikellmy` vem liberado como Administrador (`AD_ADMINISTRADORES`); os demais são liberados
um a um em Usuários › Novo. O `admin` local continua como conta de emergência (`AD_SOMENTE_LOCAL`).
Configuração, certificado e passo a passo: [docs/LOGIN_REDE.md](docs/LOGIN_REDE.md).

## Visual: FPTO Design System

A interface segue o design system dos sistemas internos da FPTO (`TI-docs/Sistemas/Padronizaçao/`,
`GUIA-DE-DESIGN.md` + `FPTO-design-system.zip`): tokens e componentes em `static/css/app.css`
(as seções 1–25 são as mesmas do Gerenciador Patrimonial; o que é só do Almoxarifado fica no fim do
arquivo), um azul institucional (`primary-600`), cores de estado só para estado (pares `-bg`/`-fg`,
usados pelo fragment `fragments/status :: pill`), tema claro/escuro por `data-theme` e logo oficial
na sidebar e no login. Ao criar telas, use só tokens (`var(--...)`), nunca cores soltas.

## Compras: perfis, decisão da Diretoria e Patrimônio

- **Perfil `COMPRAS`** (Compras/Almoxarifado): `delva.maria` (chefe), `sarah.luz` e `daisy.dias` (auxiliares),
  criados no primeiro boot com a senha padrão `Famsaudepm.` (troca dentro do sistema em "Alterar senha";
  outra senha inicial pode ser definida em `COMPRAS_SENHA_INICIAL`). Só este perfil (e ADMIN) cadastra
  pré-compras, registra a decisão da Diretoria, recebe/baixa e envia bens ao Patrimônio; `PADRAO` consulta.
- **Decisão da Diretoria**: toda pré-compra nasce "Aguardando diretoria". Em *Compras → detalhes* o setor
  registra **Diretoria autorizou** ou **Não autorizou** (com parecer; cancela a pré-compra). A baixa só é
  liberada quando autorizada. Também pela API: `POST /api/compras/{id}/autorizacao`.
- **Itens por tipo de compra**: em **ESTOQUE** só entram materiais já cadastrados no catálogo — o
  formulário tem um seletor com busca (nome, SKU, grupo/subgrupo, estoque atual) e o saldo é creditado
  na baixa. Em **DIRETA** e **PATRIMONIAL** o item não se vincula ao estoque: o colaborador descreve o
  item livremente e escolhe **grupo** (Área) e **subgrupo** (Subcategoria) na própria compra
  (`item_compra.subcategoria_id`, migration V6); a baixa dessas compras não gera movimentação.
- **Compra PATRIMONIAL**: bens permanentes, itens descritos livremente, sem movimentar estoque. No
  recebimento informa-se NF, **quem retirou** e **setor de destino**; o recebimento vai para a fila de
  envio ao **Gerenciador Patrimonial** (também disponível para compras DIRETAS via "será patrimoniado").
  Envio automático com reenvio periódico; status e botão "Reenviar agora" nos detalhes da compra.
  Contrato e o que implementar no Patrimônio: [docs/INTEGRACAO_PATRIMONIO.md](docs/INTEGRACAO_PATRIMONIO.md).
- Variáveis: `PATRIMONIO_URL`, `PATRIMONIO_USUARIO`, `PATRIMONIO_SENHA`, `PATRIMONIO_REENVIO_MS`, `COMPRAS_SENHA_INICIAL`.

## Compras: leitura automática da Parte/Ofício

Em **Nova pré-compra** o colaborador pode anexar o PDF da Parte do setor ou do Ofício da unidade.
O sistema lê o texto (PDFBox), preenche o formulário (tipo, setor, fornecedor, valor, nº da Parte,
SGD, data, assunto, solicitante e itens casados com o catálogo) e o PDF vira o anexo da compra.
Para PDFs escaneados existe leitura assistida por IA, opcional: `COMPRAS_IA_HABILITADA=true` e
`ANTHROPIC_API_KEY` no ambiente.
