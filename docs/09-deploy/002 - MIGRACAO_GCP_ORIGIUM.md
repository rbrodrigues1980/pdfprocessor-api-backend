# Migração do Google Cloud para a Origium

> Documento criado em 16/11/2026.
> Passo a passo para subir a produção no projeto da Origium em paralelo ao projeto pessoal `rrr-software-solutions`.
> O ambiente atual continua no ar, com as mesmas URLs, até o corte definitivo.
> GitHub e MongoDB Atlas permanecem onde estão. Este guia não move código nem dados.
> Todos os comandos rodam no Cloud Shell do Console. Não instale `gcloud` no computador.

---

## Sumário

1. [Objetivo](#1-objetivo)
2. [O que permanece e o que muda](#2-o-que-permanece-e-o-que-muda)
3. [Dados fixos](#3-dados-fixos)
4. [Antes de começar](#4-antes-de-começar)
5. [Passo 1 — Inventário do projeto pessoal](#5-passo-1--inventário-do-projeto-pessoal)
6. [Passo 2 — Faturamento da Origium](#6-passo-2--faturamento-da-origium)
7. [Passo 3 — Habilitar APIs](#7-passo-3--habilitar-apis)
8. [Passo 4 — IAM](#8-passo-4--iam)
9. [Passo 5 — Artifact Registry](#9-passo-5--artifact-registry)
10. [Passo 6 — Backend: GitHub, gatilho e primeiro deploy](#10-passo-6--backend-github-gatilho-e-primeiro-deploy)
11. [Passo 7 — Variáveis, acesso público e Gemini](#11-passo-7--variáveis-acesso-público-e-gemini)
12. [Passo 8 — Frontend](#12-passo-8--frontend)
13. [Passo 9 — CORS](#13-passo-9--cors)
14. [Passo 10 — Validação](#14-passo-10--validação)
15. [Passo 11 — Produção atual em paralelo](#15-passo-11--produção-atual-em-paralelo)
16. [Passo 12 — Corte definitivo](#16-passo-12--corte-definitivo)
17. [Checklist](#17-checklist)
18. [Referências](#18-referências)

---

## 1. Objetivo

A aplicação já roda em Cloud Run na conta pessoal. A Origium ganha uma cópia da mesma stack, no mesmo GitHub e no mesmo MongoDB Atlas. Quem usa o sistema hoje continua nas URLs atuais. Nada é desligado, apagado ou reconfigurado em `rrr-software-solutions` nesta fase.

O corte (avisar a URL nova e encerrar o projeto pessoal) é um passo separado, só quando a Origium estiver aceita como produção definitiva. Até lá os dois ambientes funcionam juntos.

---

## 2. O que permanece e o que muda

### Permanece

| Item | Valor |
|------|-------|
| Repositório da API | `rbrodrigues1980/pdfprocessor-api-backend`, branch `main` |
| Repositório do frontend | `rbrodrigues1980/pdfprocessor-frontend`, branch `main` |
| Banco | MongoDB Atlas, database `pdfprocessor` (a URI de produção é copiada, o cluster não muda) |
| Segredo JWT | O mesmo `JWT_SECRET` da produção atual, para os tokens já emitidos continuarem válidos |
| Região | `us-central1` |
| Quem faz deploy | O desenvolvedor, com papéis IAM no projeto da Origium |
| Produção atual | Serviços, gatilhos, URLs e variáveis de `rrr-software-solutions` seguem iguais |
| Usuários | Continuam no frontend atual até o corte definitivo |

### Passa a ser o projeto da Origium

| Item | Antes | Depois |
|------|-------|--------|
| Projeto GCP | `rrr-software-solutions` (nome `RRR-Software-Solutions`) | `origium-consultoria` (nome `Origium`) |
| Organização | Conta pessoal | `origiumconsultoria.com` |
| Número do projeto | — | `978942993643` |
| URL da API | `https://pdfprocessor-api-backend-177627167012.us-central1.run.app` | URL nova gerada pelo Cloud Run |
| URL do frontend | `https://pdfprocessor-frontend-….us-central1.run.app` | URL nova gerada pelo Cloud Run |
| Fatura do Cloud Run, Cloud Build, Artifact Registry e Vertex AI | Conta pessoal | Conta de faturamento da Origium |

O Gemini usa o projeto GCP da instância (`GOOGLE_CLOUD_PROJECT`). O `cloudbuild.yaml` da API já grava essa variável com o `$PROJECT_ID` do build. Cada projeto grava o próprio ID: a Origium fica com `origium-consultoria` e a conta pessoal continua com `rrr-software-solutions`.

### Regra enquanto os dois estão no ar

- Comandos de criação e alteração levam `--project=origium-consultoria`. No projeto pessoal, o único comando permitido nesta fase é leitura (passo 1).
- Conectar o GitHub na Origium não desliga o gatilho antigo. Um `git push` na `main` passa a publicar nos dois projetos. É isso que mantém a produção atual atualizada.
- A URL da API nova entra só na substituição `_VITE_API_URL` do gatilho da Origium. O default em `pdfprocessor-frontend/cloudbuild.yaml` e no `Dockerfile` continua apontando para `https://pdfprocessor-api-backend-177627167012.us-central1.run.app`. Mudar esse default agora faria o frontend da conta pessoal passar a chamar a API nova.
- Para testar só a Origium, use **Executar** no gatilho dela. Um commit vazio na `main` também republica a produção atual.
- Os dois Cloud Runs usam o mesmo MongoDB. Um cadastro feito numa URL aparece na outra.
- CORS, memória e segredos da conta pessoal não são alterados.

---

## 3. Dados fixos

Use estes valores em todos os comandos. Não invente outro ID.

| Campo | Valor |
|-------|-------|
| Projeto novo | `origium-consultoria` |
| Número | `978942993643` |
| Nome | `Origium` |
| Organização | `origiumconsultoria.com` |
| Projeto antigo | `rrr-software-solutions` |
| Região | `us-central1` |
| Serviço da API | `pdfprocessor-api-backend` |
| Serviço do frontend | `pdfprocessor-frontend` |
| Repositório de imagens | `cloud-run-source-deploy` (o nome que o `cloudbuild.yaml` da API já usa) |

Limites da API, já versionados em `pdfprocessor-api-backend/cloudbuild.yaml` (esta é a fonte da verdade; o guia [001](./001%20-%20DEPLOY_GOOGLE_CLOUD_RUN.md) ainda cita 2 GiB e 1 CPU):

| Configuração | Valor |
|--------------|-------|
| Memória | 4 GiB |
| CPU | 2 |
| Concorrência | 2 |
| Timeout | 900 s |
| Mínimo de instâncias | 1 |
| Máximo de instâncias | 8 |
| Ambiente | gen2, CPU boost, sem CPU throttling |
| Acesso | público (a API autentica com JWT) |

Frontend (nginx):

| Configuração | Valor |
|--------------|-------|
| Memória | 256 MiB |
| CPU | 1 |
| Concorrência | 80 |
| Timeout | 300 s |
| Mínimo de instâncias | 0 |
| Máximo de instâncias | 3 |
| Porta | 8080 |
| Acesso | público |

Com `min-instances=1` na API, a fatura da Origium começa no momento em que o serviço sobe, mesmo sem usuários. A conta pessoal continua cobrando do mesmo jeito: os dois projetos ficam no ar de propósito até o corte definitivo.

---

## 4. Antes de começar

Tudo acontece no navegador. O Console já está no projeto Origium e o Cloud Shell já mostra `(origium-consultoria)` no prompt. O `gcloud` e o `curl` vêm prontos nessa sessão. Não rode `gcloud auth login` e não instale nada na sua máquina.

### Abrir o Cloud Shell

1. No canto superior direito do Console, clique no ícone de terminal (**Ativar o Cloud Shell**).
2. Espere o prompt terminar com `(origium-consultoria)`. O usuário antes do `@cloudshell` é quem está logado no Console.
3. Confira o projeto com:

```bash
gcloud config get-value project
```

A resposta tem de ser `origium-consultoria`. Se o prompt mostrar outro projeto, volte o seletor de projetos do Console para **Origium** e abra o shell de novo.

Cole um comando por vez. A barra invertida não é necessária: cada bloco deste guia já está em uma linha.

### Dois projetos, um shell

| O que você vai fazer | Onde |
|----------------------|------|
| Criar API, frontend, gatilho, IAM, faturamento | Este shell, projeto `origium-consultoria` |
| Só ler URI, JWT e gatilhos atuais | O mesmo shell, com `--project=rrr-software-solutions` |

Se a leitura do projeto pessoal responder `PERMISSION_DENIED`, essa conta Google não enxerga `rrr-software-solutions`. Aí, no seletor de projetos, entre em **RRR-Software-Solutions** (conta pessoal), abra o Cloud Shell, rode só o passo 1, copie os valores e volte o seletor para **Origium** antes de qualquer comando de criação.

### Segredos

O passo 1 imprime a URI do Mongo e o `JWT_SECRET` na tela do shell. Copie para um bloco de notas fora do Git e fora deste arquivo. Não cole esses valores no chat. Depois rode `clear` para tirar da tela. O histórico da sessão ainda guarda a linha; ao terminar a migração, feche o Cloud Shell (**Encerrar** no menu do terminal).

O aviso **"Você não tem permissão para exibir as configurações de transparência no acesso"** não bloqueia deploy. Falta o papel de admin de tags. Pode seguir.

Confirme o faturamento no passo 2 antes de criar Cloud Run.

---

## 5. Passo 1 — Inventário do projeto pessoal

Somente leitura, no Cloud Shell. Não altera o serviço que está no ar. Se o shell ainda estiver em `(origium-consultoria)`, os `--project=` abaixo alcançam a conta pessoal sem trocar o prompt.

```bash
gcloud run services list --project=rrr-software-solutions --region=us-central1
```

```bash
gcloud run services describe pdfprocessor-api-backend --project=rrr-software-solutions --region=us-central1 --format="yaml(spec.template.spec.containers[0].env,spec.template.metadata.annotations)"
```

```bash
gcloud builds triggers list --project=rrr-software-solutions
```

Copie, para usar no projeto novo, estas variáveis da API. Anote só os valores, fora do Git:

| Variável | Por que copiar |
|----------|----------------|
| `SPRING_PROFILES_ACTIVE` | Em produção é `prod` |
| `SPRING_DATA_MONGODB_URI` | Mesmo Atlas, mesmo database `pdfprocessor` |
| `JWT_SECRET` | Mesmo valor, senão todo mundo precisa logar de novo e tokens antigos quebram |
| `JWT_EXPIRATION` | Só se estiver definida no serviço |
| `JWT_REFRESH_EXPIRATION` | Só se estiver definida no serviço |
| `APP_CORS_EXTRA_ORIGINS` | Vai ser trocada pela URL nova do frontend no passo 9 |
| `GEMINI_LOCATION`, `GEMINI_MODEL`, `GEMINI_FALLBACK_MODEL` | Só se estiverem definidas; os defaults do código já são `us-central1`, `gemini-2.5-flash` e `gemini-2.5-pro` |

`GOOGLE_CLOUD_PROJECT` não se copia. O deploy novo grava `origium-consultoria`.

A flag de Gemini ligada ou desligada fica no MongoDB (configuração da aplicação). Como o banco não muda, essa preferência continua. O que o projeto novo precisa ter é a API do Vertex AI e a permissão da conta de serviço (passo 7).

---

## 6. Passo 2 — Faturamento da Origium

No Console, com o projeto `origium-consultoria` selecionado:

**IAM e administrador → Configurações → Conta de faturamento → Gerenciar o faturamento**

A conta vinculada tem de ser a da Origium. Se aparecer a conta pessoal, troque antes de criar serviço. Criar o projeto dentro da organização `origiumconsultoria.com` não escolhe sozinho a conta de cobrança.

No mesmo Cloud Shell, com o prompt em `(origium-consultoria)`:

```bash
gcloud billing projects describe origium-consultoria
```

O `billingAccountName` deve ser o da empresa. Se precisar listar as contas que o seu usuário enxerga:

```bash
gcloud billing accounts list
```

Vincular (só se a conta atual estiver errada; troque `BILLING_ACCOUNT_ID`):

```bash
gcloud billing projects link origium-consultoria --billing-account=BILLING_ACCOUNT_ID
```

---

## 7. Passo 3 — Habilitar APIs

```bash
gcloud services enable run.googleapis.com cloudbuild.googleapis.com artifactregistry.googleapis.com aiplatform.googleapis.com secretmanager.googleapis.com logging.googleapis.com --project=origium-consultoria
```

| API | Para que |
|-----|----------|
| `run.googleapis.com` | Cloud Run |
| `cloudbuild.googleapis.com` | Build a cada push na `main` |
| `artifactregistry.googleapis.com` | Imagens Docker |
| `aiplatform.googleapis.com` | Gemini via Vertex AI |
| `secretmanager.googleapis.com` | Opcional nesta migração; útil para tirar `JWT_SECRET` e a URI do painel do Cloud Run depois |
| `logging.googleapis.com` | Logs do Cloud Run |

---

## 8. Passo 4 — IAM

A Origium permanece **Owner** e **administrador da conta de faturamento**. O desenvolvedor precisa conseguir fazer deploy e ler log. Se você criou o projeto, confira em **IAM** se o seu usuário continua com um papel de edição. Peça ao admin da Origium para manter esses papéis:

| Membro | Papel |
|--------|-------|
| Admin da Origium | `roles/owner` e admin de faturamento |
| Usuário do desenvolvedor | `roles/run.admin` |
| Usuário do desenvolvedor | `roles/cloudbuild.builds.editor` |
| Usuário do desenvolvedor | `roles/artifactregistry.admin` |
| Usuário do desenvolvedor | `roles/logging.viewer` |
| Usuário do desenvolvedor | `roles/serviceusage.serviceUsageAdmin` |
| Usuário do desenvolvedor | `roles/iam.serviceAccountUser` |

Exemplo para um papel (repita trocando `--role`):

```bash
gcloud projects add-iam-policy-binding origium-consultoria --member="user:SEU_EMAIL" --role="roles/run.admin"
```

A conta de serviço que o Cloud Build usa para publicar imagem e fazer deploy também precisa de permissão. No Console isso costuma ser concedido ao conectar o GitHub. Se o primeiro build falhar com `PERMISSION_DENIED`, conceda à conta que aparece no gatilho:

| Papel | Motivo |
|-------|--------|
| `roles/run.admin` | `gcloud run deploy` |
| `roles/artifactregistry.writer` | Push da imagem |
| `roles/iam.serviceAccountUser` | Rodar a revisão com a conta de serviço do Cloud Run |
| `roles/logging.logWriter` | Log do build |

A conta clássica do Cloud Build neste projeto é `978942993643@cloudbuild.gserviceaccount.com`. Organizações novas às vezes usam outra conta, escolhida na tela do gatilho. Use a que o Console mostrar.

---

## 9. Passo 5 — Artifact Registry

O `cloudbuild.yaml` da API publica em `us-central1-docker.pkg.dev/$PROJECT_ID/cloud-run-source-deploy/pdfprocessor-api-backend`.

```bash
gcloud artifacts repositories create cloud-run-source-deploy --repository-format=docker --location=us-central1 --project=origium-consultoria --description="Imagens Cloud Run do PDF Processor"
```

Se o comando responder que o repositório já existe, siga em frente. O assistente de implantação contínua do Cloud Run também cria esse repositório; criar antes evita falha no primeiro build.

---

## 10. Passo 6 — Backend: GitHub, gatilho e primeiro deploy

A conexão do GitHub com o Cloud Build é por projeto. Criar a conexão em `origium-consultoria` deixa a conexão de `rrr-software-solutions` como está. Os repositórios continuam em `rbrodrigues1980`.

### Pelo Console

1. Selecione o projeto `origium-consultoria`.
2. **Cloud Run → Criar serviço → Implantação contínua a partir de um repositório**.
3. Conecte o GitHub e autorize o acesso a `rbrodrigues1980/pdfprocessor-api-backend`.
4. Branch: `main`.
5. Tipo de build: **Arquivo de configuração do Cloud Build**, caminho `cloudbuild.yaml` (não use o modo Dockerfile puro: ele ignora memória, CPU e o kaniko).
6. Região: `us-central1`.
7. Nome do serviço: `pdfprocessor-api-backend`.
8. Autenticação: **Permitir invocações não autenticadas**.
9. Crie e acompanhe o build em **Cloud Build → Histórico**. A primeira build leva cerca de 7 minutos. As seguintes, com cache, cerca de 2 a 3 minutos.

O `gcloud run deploy` desse arquivo cria o serviço se ele ainda não existir e reaplica os limites (4 GiB, 2 CPU, concorrência 2, timeout 900, min 1, max 8, gen2).

### Acesso público, se o assistente não tiver marcado

O `cloudbuild.yaml` não envia `--allow-unauthenticated`. Se a URL responder 403:

```bash
gcloud run services add-iam-policy-binding pdfprocessor-api-backend --project=origium-consultoria --region=us-central1 --member=allUsers --role=roles/run.invoker
```

### URL nova

```bash
gcloud run services describe pdfprocessor-api-backend --project=origium-consultoria --region=us-central1 --format="value(status.url)"
```

Guarde essa URL. Ela entra no frontend e nos testes. O health ainda pode falhar neste momento: faltam Mongo e JWT (passo 7).

---

## 11. Passo 7 — Variáveis, acesso público e Gemini

`--update-env-vars` faz merge. Não use `--set-env-vars` aqui: esse outro flag apaga `GOOGLE_CLOUD_PROJECT`, que o pipeline acabou de gravar.

O Cloud Shell é bash. A URI do Mongo contém `&`. Envolva o valor inteiro de `--update-env-vars` em aspas simples para o shell não quebrar a linha no meio da senha.

```bash
gcloud run services update pdfprocessor-api-backend --project=origium-consultoria --region=us-central1 --update-env-vars 'SPRING_PROFILES_ACTIVE=prod,SPRING_DATA_MONGODB_URI=COLE_A_URI,JWT_SECRET=COLE_O_SEGREDO'
```

Se no inventário existirem `JWT_EXPIRATION` ou `JWT_REFRESH_EXPIRATION`, inclua as duas no mesmo `--update-env-vars`.

`APP_CORS_EXTRA_ORIGINS` fica para o passo 9, quando a URL do frontend existir.

### Vertex AI (Gemini)

A conta de serviço que executa o Cloud Run precisa de `roles/aiplatform.user`. Sem isso a extração por IA responde `PERMISSION_DENIED`. Não crie arquivo JSON de credencial no Cloud Run.

```bash
gcloud run services describe pdfprocessor-api-backend --project=origium-consultoria --region=us-central1 --format="value(spec.template.spec.serviceAccountName)"
```

Se o resultado vier vazio, a conta em uso é a padrão do Compute:

`978942993643-compute@developer.gserviceaccount.com`

```bash
gcloud projects add-iam-policy-binding origium-consultoria --member="serviceAccount:978942993643-compute@developer.gserviceaccount.com" --role="roles/aiplatform.user"
```

Troque o e-mail se o `describe` tiver devolvido outra conta.

Confirme a variável de projeto:

```bash
gcloud run services describe pdfprocessor-api-backend --project=origium-consultoria --region=us-central1 --format="yaml(spec.template.spec.containers[0].env)"
```

`GOOGLE_CLOUD_PROJECT` deve ser `origium-consultoria`.

Detalhes do modelo e da habilitação pela API de configuração: [001 - API_GEMINI_AI.md](../08-inteligencia-artificial/001%20-%20API_GEMINI_AI.md).

---

## 12. Passo 8 — Frontend

O `cloudbuild.yaml` do frontend faz `gcloud run services update`. O primeiro build falha se o serviço ainda não existe. A URL da API é gravada no JavaScript no momento do build (`VITE_API_URL`). Hoje o default, no `cloudbuild.yaml` e no `ARG` do `Dockerfile`, ainda aponta para a API da conta pessoal:

`https://pdfprocessor-api-backend-177627167012.us-central1.run.app`

Um build sem substituição continua chamando a conta pessoal.

### 8.1. Criar o serviço (uma vez)

A imagem `hello` só reserva o serviço na porta 8080. O gatilho substitui a imagem em seguida.

```bash
gcloud run deploy pdfprocessor-frontend --project=origium-consultoria --region=us-central1 --image=us-docker.pkg.dev/cloudrun/container/hello --allow-unauthenticated --port=8080 --memory=256Mi --cpu=1 --concurrency=80 --timeout=300 --min-instances=0 --max-instances=3 --ingress=all
```

### 8.2. Gatilho com a URL nova da API

1. **Cloud Build → Gatilhos → Criar gatilho** no projeto `origium-consultoria`.
2. Repositório: `rbrodrigues1980/pdfprocessor-frontend`.
3. Branch: `^main$`.
4. Tipo: arquivo de configuração do Cloud Build, caminho `cloudbuild.yaml`.
5. Região do build: a mesma usada no backend (global ou `us-central1`, conforme o Console oferecer para o gatilho).
6. Na seção **Variáveis de substituição**, defina:

| Variável | Valor |
|----------|-------|
| `_VITE_API_URL` | A URL do passo 6, sem barra no final |
| `_VITE_APP_NAME` | `PDF Processor` |

As variáveis `_AR_HOSTNAME`, `_AR_PROJECT_ID`, `_AR_REPOSITORY`, `_DEPLOY_REGION`, `_PLATFORM` e `_SERVICE_NAME` são injetadas quando o gatilho é o de implantação contínua criado pelo Cloud Run. Se você criar o gatilho à mão e o build falhar dizendo que `_AR_HOSTNAME` está vazio, crie o gatilho pelo assistente do Cloud Run (serviço `pdfprocessor-frontend`, repositório do frontend, arquivo `cloudbuild.yaml`) e só então edite a substituição `_VITE_API_URL`.

7. Rode o gatilho pelo botão **Executar**. Isso publica só na Origium. Um push na `main` também serve, e nesse caso o gatilho da conta pessoal publica de novo a produção atual, ainda com a URL antiga da API, porque o arquivo no Git não muda.

O build de frontend leva cerca de 3 a 4 minutos na primeira vez e 1 a 2 minutos com cache.

### 8.3. O que fica no Git durante o paralelo

Deixe estes defaults como estão, apontando para a API da conta pessoal:

- `pdfprocessor-frontend/cloudbuild.yaml`, chave `_VITE_API_URL`
- `pdfprocessor-frontend/Dockerfile`, linha `ARG VITE_API_URL=...`

A Origium usa a substituição do gatilho (passo 8.2), que só vale naquele projeto. A troca desses arquivos entra no corte definitivo (passo 12), depois de desligar o gatilho antigo. Se a troca for para a `main` antes disso, o próximo build da conta pessoal grava a URL nova no frontend que os usuários usam hoje.

### 8.4. URL do frontend

```bash
gcloud run services describe pdfprocessor-frontend --project=origium-consultoria --region=us-central1 --format="value(status.url)"
```

---

## 13. Passo 9 — CORS

O comando abaixo é só no projeto `origium-consultoria`. Sem a URL nova do frontend em `APP_CORS_EXTRA_ORIGINS`, o browser bloqueia login e upload na Origium. Não rode o equivalente em `rrr-software-solutions`: o CORS de lá já atende o frontend atual.

```bash
gcloud run services update pdfprocessor-api-backend --project=origium-consultoria --region=us-central1 --update-env-vars "APP_CORS_EXTRA_ORIGINS=https://URL-DO-FRONTEND"
```

Use a URL exata do passo 8.4, com `https://` e sem barra no final. Várias origens se separam por vírgula.

O serviço sobe uma revisão nova. Espere ela ficar verde antes de testar no browser.

---

## 14. Passo 10 — Validação

Os testes desta tabela são na URL nova. Rode o `curl` no Cloud Shell. As páginas (Swagger, frontend, login) abra numa aba do mesmo navegador. A URL atual permanece o endereço dos usuários. Abra as duas e confirme que a atual continua no login e num fluxo que você já usa.

| Teste | Comando ou ação | Resultado esperado |
|-------|-----------------|--------------------|
| API no ar | `curl https://URL-DA-API/actuator/health` | `{"status":"UP"}` |
| Swagger | Abrir `https://URL-DA-API/swagger-ui.html` | Página abre com chamadas `https://` |
| Mongo e JWT | `POST https://URL-DA-API/api/v1/auth/login` com um usuário real | Token JWT |
| Frontend | Abrir a URL do frontend | Tela de login |
| Login no browser | Entrar com o mesmo usuário | Sem erro de CORS no console |
| Upload | Enviar um PDF pequeno | Processamento conclui |
| Gemini | Processar um PDF que dependa de IA | Sem `PERMISSION_DENIED` nos logs |

Logs da API:

```bash
gcloud logging read "resource.type=cloud_run_revision AND resource.labels.service_name=pdfprocessor-api-backend" --project=origium-consultoria --limit=30 --freshness=1h
```

Se o login falhar com erro de Mongo, a URI copiada está errada ou o Atlas está filtrando o IP de saída (passo 11). Se o health estiver `UP` e só o login falhar, o processo subiu e o problema é credencial ou rede até o Atlas.

---

## 15. Passo 11 — Produção atual em paralelo

Com a validação do passo 10 ok, pare por aqui. Os usuários seguem na URL de `rrr-software-solutions`. A URL da Origium fica disponível para conferência.

Os dois lados leem e gravam o mesmo Atlas. Um documento enviado numa URL aparece na outra. Confira em **Network Access** do cluster:

- Lista aberta (`0.0.0.0/0`): nada a fazer. Os dois Cloud Runs alcançam o banco.
- Allowlist de IPs: o Cloud Run da Origium sai por outros endereços. Inclua o egress novo sem remover o que já libera a produção atual. Os dados permanecem no mesmo cluster.

Push na `main` atualiza os dois ambientes. A conta pessoal segue com a URL antiga da API porque o default do frontend no Git não foi trocado. A Origium segue com `_VITE_API_URL` do gatilho dela.

A fatura pessoal continua até o passo 12. Esse passo espera a decisão de migrar de vez.

---

## 16. Passo 12 — Corte definitivo

Execute esta seção só quando a Origium for aceita como produção. Até lá, não desative gatilho, não apague serviço e não encerre o projeto pessoal.

Ordem obrigatória: primeiro o gatilho antigo sai, depois o Git muda a URL. O inverso faz o frontend que está em uso passar a chamar a API nova no meio do corte.

1. Avise a URL nova do frontend e confirme que o uso do dia a dia cabe nela.
2. **Cloud Build → Gatilhos** no projeto `rrr-software-solutions`: desative ou apague os gatilhos de `pdfprocessor-api-backend` e `pdfprocessor-frontend`.

```bash
gcloud builds triggers list --project=rrr-software-solutions
```

Para cada gatilho listado:

```bash
gcloud builds triggers delete NOME_DO_GATILHO --project=rrr-software-solutions
```

3. Aí sim, na `main`, troque o default da API para a URL da Origium:

- `pdfprocessor-frontend/cloudbuild.yaml`, chave `_VITE_API_URL`
- `pdfprocessor-frontend/Dockerfile`, linha `ARG VITE_API_URL=...`

O push publica só na Origium, porque o gatilho antigo já não existe.

4. Confirme de novo health, login e um upload na URL nova. A URL antiga ainda responde até o item 5.

5. Apague os dois serviços da conta pessoal. Isso encerra a instância mínima da API nessa conta.

```bash
gcloud run services delete pdfprocessor-api-backend --project=rrr-software-solutions --region=us-central1
```

```bash
gcloud run services delete pdfprocessor-frontend --project=rrr-software-solutions --region=us-central1
```

6. Opcional, depois de alguns dias sem acesso à URL antiga: **Configurações → Encerrar** no projeto `rrr-software-solutions`. Encerrar é reversível por um período e tira o faturamento daquele projeto. Não encerre `origium-consultoria`.

Imagens no Artifact Registry do projeto antigo deixam de gerar custo relevante quando o projeto é encerrado. Não há dados de negócio nesse registry: as imagens são só o build do Git.

---

## 17. Checklist

### Projeto Origium

- [ ] Projeto `origium-consultoria`, número `978942993643`, organização `origiumconsultoria.com`
- [ ] Faturamento vinculado à conta da Origium
- [ ] APIs habilitadas (Run, Build, Artifact Registry, Vertex AI, Secret Manager, Logging)
- [ ] Desenvolvedor com papéis de deploy; Origium permanece Owner
- [ ] Repositório `cloud-run-source-deploy` em `us-central1`

### Backend

- [ ] Gatilho da `main` usando `cloudbuild.yaml`
- [ ] Serviço `pdfprocessor-api-backend` em `us-central1`
- [ ] Acesso público (`allUsers` como `roles/run.invoker`)
- [ ] `SPRING_PROFILES_ACTIVE=prod`
- [ ] `SPRING_DATA_MONGODB_URI` igual à de produção (não commitada)
- [ ] `JWT_SECRET` igual ao de produção (não commitado)
- [ ] `GOOGLE_CLOUD_PROJECT=origium-consultoria`
- [ ] Conta de serviço do Cloud Run com `roles/aiplatform.user`

### Frontend

- [ ] Serviço `pdfprocessor-frontend` criado antes do primeiro `services update`
- [ ] Substituição `_VITE_API_URL` no gatilho da Origium, com a URL nova da API
- [ ] Default de `_VITE_API_URL` no Git ainda aponta para a API de `rrr-software-solutions`
- [ ] `APP_CORS_EXTRA_ORIGINS` só na API da Origium, com a URL nova do frontend

### Paralelo (produção atual intacta)

- [ ] `/actuator/health` da API nova retorna `UP`
- [ ] Login na API nova devolve JWT
- [ ] Frontend novo abre, login no browser sem CORS, upload de PDF funciona
- [ ] Extração com Gemini na Origium sem `PERMISSION_DENIED`
- [ ] URL atual abre, login e um fluxo do dia a dia continuam iguais
- [ ] Gatilhos e serviços de `rrr-software-solutions` continuam ativos

### Corte definitivo (só quando decidir)

- [ ] Usuários avisados da URL nova
- [ ] Gatilhos do projeto `rrr-software-solutions` removidos antes de mudar o Git
- [ ] Default de `_VITE_API_URL` atualizado em `cloudbuild.yaml` e no `ARG` do `Dockerfile`
- [ ] Serviços Cloud Run do projeto pessoal apagados

---

## 18. Referências

| Documento | Uso |
|-----------|-----|
| [001 - DEPLOY_GOOGLE_CLOUD_RUN.md](./001%20-%20DEPLOY_GOOGLE_CLOUD_RUN.md) | Histórico do primeiro deploy, problemas de porta, HTTPS, OOM e logging. Limites de CPU/memória desse arquivo estão defasados: vale o `cloudbuild.yaml`. |
| [001 - API_GEMINI_AI.md](../08-inteligencia-artificial/001%20-%20API_GEMINI_AI.md) | Vertex AI, modelos e habilitação da IA |
| `pdfprocessor-api-backend/cloudbuild.yaml` | Build kaniko e limites do Cloud Run da API |
| `pdfprocessor-frontend/cloudbuild.yaml` | Build do frontend e `VITE_API_URL` |
| `pdfprocessor-frontend/DEPLOY_GOOGLE_CLOUD_RUN.md` | Detalhe do nginx, porta e custo do frontend |

Segredos não entram neste arquivo. `PROJECT_ID` de todos os comandos do destino é `origium-consultoria`.
