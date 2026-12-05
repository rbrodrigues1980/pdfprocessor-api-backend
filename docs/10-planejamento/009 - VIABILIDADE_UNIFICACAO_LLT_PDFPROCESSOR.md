# 009 — Viabilidade: unificação LLT × PDF Processor

| | |
|---|---|
| **Tipo** | Levantamento / decisão de arquitetura (sem implementação) |
| **Data** | 13/11/2026 |
| **Sistemas** | [LegalTech / LLT](D:/dev/projects/LegalTech) · [PDF Processor](D:/dev/projects/pdfprocessor) |
| **Fontes** | `LegalTech/docs/VISAO_GERAL.md`, `regras.md`, `src/llt/` · docs de arquitetura, modelagem Mongo e upload/process do PDF Processor |
| **Objetivo** | Avaliar se unificar é viável; **qual direção** é menos onerosa; o quê/como fazer; integrações; cronograma |

---

## 1. Resumo executivo e veredito

**Unificar é viável** e alinhado ao problema real: hoje o LLT organiza a documentação no Google Drive e o PDF Processor extrai/consolida — mas o elo entre eles é **upload manual**, caro e frágil.

**Storage:** tirar os PDFs do **GridFS (Mongo Atlas)** e manter os bytes no **Google Drive**, com Mongo só para metadados e resultados de extração, é **recomendado** (modelo híbrido). Reduz custo de storage e mantém a hierarquia operacional LBS.

**Direção recomendada (menos onerosa e mais vantajosa):**

> **Hipótese B — trazer o que o LLT faz para dentro do PDF Processor**  
> (UI React + API Java + motor de organização Python + Drive como blob store)

**Não recomendado como caminho principal:**

> **Hipótese A — levar o PDF Processor para dentro do LLT**  
> (reescrever ou rehospedar extração/IR/multi-tenant/React no ecossistema Python + Supabase + notebook)

Motivo em uma frase: o PDF Processor já é o **produto de extração em produção**; o núcleo portável do LLT é **menor e isolável**; o objetivo “Drive + sem upload” encaixa em B sem abandonar Cloud Run, JWT e o domínio de cálculo já pago.

Detalhamento completo na [§3](#3-comparativo-detalhado-de-direção).

---

## 2. Contexto dos dois sistemas hoje

### 2.1 Comparativo rápido

| Dimensão | LLT (LegalTech) | PDF Processor |
|---|---|---|
| **Papel** | Classificar, unir/fatiar, organizar pastas no Drive, faltantes, aprovações | Extrair contracheques/IR/informes, consolidar, Excel, simulador IR |
| **Stack** | Python 3.11+, PyMuPDF, Tesseract, Typer, FastAPI (painel estático) | Java 21, Spring WebFlux, React/TS, PDFBox, iText, Gemini |
| **Banco / auth** | Supabase (Postgres, Auth, RLS, Realtime) | MongoDB Atlas + JWT, 2FA, multi-tenant |
| **Storage de PDF** | Google Drive (FS local `G:\` sincronizado) | **GridFS** (`fs.files` / `fs.chunks`) |
| **Entrada** | Pasta `01 - ORGANIZAÇÃO GERAL` (e etapas 02–11) | Upload HTTP (multipart) por CPF |
| **Deploy** | Notebook Windows + portal HTML (publicação ainda parcial) | Cloud Run / Docker / K8s |
| **Maturidade** | Código fases 0–11 + ~470 testes; gaps ops (portal, SMTP, Apps Script, validação real em lote) | Extração/IR/auth/tenants em uso; **sem** organização Drive |
| **UI** | Portal HTML único (`interface/`) por perfil | React (persons, documents, incometax, users…) |

### 2.2 Organograma atual (dois produtos)

```mermaid
flowchart TB
  subgraph usuarios [Usuarios]
    ADM[ADM]
    Time[Time / Gestao / LBS]
  end
  subgraph lltEco [LLT]
    PortalLLT[Portal HTML + Painel 8765]
    MotorLLT[Motor Python]
    Supa[(Supabase)]
  end
  subgraph drive [Google Drive LBS]
    E01[Etapa 01 entrada]
    E02a11[Etapas 02 a 11]
    Backup[Backup_LBS]
  end
  subgraph pdfp [PDF Processor]
    UIReact[React]
    APIJava[API Spring]
    Mongo[(Mongo metadados)]
    GridFS[(GridFS PDFs)]
  end
  ADM --> PortalLLT
  Time --> PortalLLT
  PortalLLT --> Supa
  MotorLLT --> Supa
  MotorLLT --> E01
  MotorLLT --> E02a11
  MotorLLT --> Backup
  ADM -.->|baixa PDF e faz upload manual| UIReact
  UIReact --> APIJava
  APIJava --> Mongo
  APIJava --> GridFS
```

O gargalo: **organização e extração não conversam**. O valor do arquivo organizado no Drive não chega ao Processor sem intervenção humana.

### 2.3 Organograma alvo (uma aplicação — direção B)

```mermaid
flowchart TB
  subgraph usuarios2 [Usuarios]
    ADM2[ADM]
    Time2[Time / Gestao / LBS]
  end
  subgraph app [PDF Processor unificado]
    UI2[React unificado]
    API2[Spring API]
    Motor2[Motor organizacao Python]
    Mongo2[(Mongo so metadados e entries)]
  end
  subgraph drive2 [Google Drive]
    Hier[Hierarquia 01-11 + PDFs unificados]
    Bak2[Backup_LBS]
  end
  ADM2 --> UI2
  Time2 --> UI2
  UI2 --> API2
  API2 --> Mongo2
  API2 --> Motor2
  Motor2 --> Hier
  Motor2 --> Bak2
  API2 -->|"download sob demanda por driveFileId"| Hier
```

Caminho feliz: **organizar no Drive → processar na mesma UI**, sem upload.

---

## 3. Comparativo detalhado de direção

### 3.0 As duas hipóteses

| Hipótese | Significado |
|---|---|
| **A — PDF Processor → LLT** | Absorver extração, IR, Excel, multi-tenant e a experiência React/JWT **dentro** do ecossistema LLT (Python + Supabase + Drive + notebook/portal) |
| **B — LLT → PDF Processor** | Absorver organização, classificação, unir/fatiar, faltantes e aprovações **dentro** do produto PDF Processor (Java + React + Mongo + Drive) |

Ambas buscam **uma única aplicação**. A diferença é **qual base sobrevive** e o que precisa ser portado.

```mermaid
flowchart LR
  subgraph hipA [Hipotese A]
    LLTbase[LLT como base]
    PPpack[Dominio PDF Processor]
    PPpack -->|portar ou reescrever| LLTbase
  end
  subgraph hipB [Hipotese B]
    PPbase[PDF Processor como base]
    LLTpack[Nucleo LLT]
    LLTpack -->|embutir motor + telas| PPbase
  end
```

---

### 3.1 Matriz de critérios (A vs B)

Legenda de esforço relativo: **B** = bem menor · **M** = médio · **A** = alto · **MA** = muito alto.  
“Vantagem” = direção menos onerosa **nesse critério**.

| # | Critério | Hipótese A (→ LLT) | Hipótese B (→ PDF Processor) | Vantagem |
|---|---|---|---|---|
| 1 | **Maturidade / deploy** | LLT: motor forte, portal/ops incompletos; base notebook | Processor: Cloud Run, multi-tenant, UI React em produção | **B** |
| 2 | **Superfície a portar** | Parsers CAIXA/FUNCEF/SABESP, IR iText/Gemini, Excel, simulador, auth, tenants, React | Núcleo ~2–3k linhas (`leitura`, `classificacao`, `organizacao`, `execucao`, `regras`) + telas ADM | **B** |
| 3 | **Testes / regressão** | Revalidar domínio de extração inteiro em outro stack; risco alto de regressão silenciosa em rubricas | Manter suíte Java; reaproveitar ~470 pytest do motor (com adapter Drive) | **B** |
| 4 | **Auth / multi-tenant** | Reconstruir JWT/2FA/tenants no Supabase RLS **ou** abandonar multi-tenant maduro | Mapear perfis LBS/Gestão/Time/ADM para roles já existentes | **B** |
| 5 | **Storage / Drive** | Drive já é nativo; GridFS some “de graça” se Processor morrer — mas entries/IR precisam de novo modelo | Trocar GridFS por Drive API (trabalho médio) alinhado ao pedido de custo Atlas | **Empate técnico** (A nasce no Drive; B precisa migrar storage — mas B já precisa disso de qualquer forma) |
| 6 | **UI** | Portal HTML LLT ou rehospedar React no ecossistema LLT | Estender React atual (padrão do time do Processor) | **B** |
| 7 | **Operação LBS (01–11)** | Nativo (varredura, etapas, faltantes) | Precisa incorporar motor + regras; Drive continua fonte da verdade | **A** (partida); **B alcança** na Fase 2–4 |
| 8 | **Tempo até “um app só” usável** | Longo: não há produto único até a extração estar de pé no LLT | Médio: extração já existe; valor aparece ao plugar organização + Drive | **B** |
| 9 | **Custo operacional contínuo** | Supabase + notebook + Drive; perde economia de escala Cloud Run/Mongo já pagos, ou paga os dois | Atlas mais leve (sem GridFS) + Drive + worker; um auth, um front | **B** |
| 10 | **Risco de parar o que já processa** | Alto: mexer no “miolo que gera valor de cálculo” | Menor: extração permanece; risco concentrado em storage/jobs | **B** |
| 11 | **Skills da equipe** | Depende: se só Python, A parece natural — mas o domínio Java não some | Manter Java/React; Python só no worker (já existe no LLT) | **B** (no cenário atual do monorepo Processor) |
| 12 | **“Sem upload manual”** | Possível (Drive nativo), **depois** de portar o processador | Possível e natural: `driveFileId` → `DocumentProcessUseCase` | **B** (caminho mais curto até o loop fechado) |

#### Esforço relativo por bloco

| Bloco de trabalho | Esforço em A | Esforço em B |
|---|---|---|
| Manter extração/IR/Excel intactos | MA (portar/reescrever) | **B** (já está) |
| Organização Drive (classificar/unir/faltantes) | **B** (já está) | A (embutir motor) |
| Auth multi-tenant produção | A–MA | **B** |
| UI única moderna | A (React no LLT ou conviver HTML) | M (novas abas) |
| Storage Drive sem GridFS | **B** | M |
| Deploy cloud único | A–MA (LLT não nasceu Cloud Run) | M (worker + Drive API) |
| Desligar o outro sistema | A (desligar Processor cedo é perigoso) | M (desligar portal Supabase por fases) |

---

### 3.2 O que teria que ser movido

#### Hipótese A — levar o PDF Processor para o LLT

**Opção A1 — reescrita / porte real (única que gera “um app” de verdade)**

| Peça do Processor | Destino no LLT | Complexidade |
|---|---|---|
| `DocumentProcessUseCase` + parsers | Python (PyMuPDF/regex) ou serviço embutido | Muito alta |
| IR (iText + Gemini) | Reimplementar ou chamar Vertex de Python | Alta |
| Excel / consolidação / simulador | openpyxl + regras | Alta |
| Persons / entries / rubricas | Schema Supabase equivalente ao Mongo | Alta |
| Auth JWT, 2FA, tenants, EVALUATOR | Auth Supabase + RLS refeitos | Alta |
| Frontend React | Reescrever telas no portal HTML **ou** hospedar React falando com Supabase | Alta |
| Cloud Run | Reinventar deploy do “Processor dentro do LLT” | Alta |

**Opção A2 — LLT chama a API Java como satélite**

- Parece barato no curto prazo.
- **Não cumpre** “uma única aplicação”: continuam dois deploys, dois auths (ou BFF frágil), dois modelos de dados, dois storages.
- O upload pode até ser automatizado (LLT → API), mas a operação e o custo cognitivo de **dois produtos** permanecem.

#### Hipótese B — trazer o LLT para o PDF Processor

| Peça do LLT | Destino no Processor | Complexidade |
|---|---|---|
| `leitura`, `classificacao`, `regras/*` | Worker Python (reuso) | Média (adapter I/O) |
| `organizacao`, `execucao`, `cache_leituras` | Worker + jobs Mongo | Alta (sair de `G:\` → Drive API) |
| `relatorio`, `aprovacoes` | API + UI React + Mongo | Média–alta |
| `motor` / `comandos` (Supabase) | `organization_jobs` no Mongo + heartbeat | Média |
| Portal HTML / Supabase Auth | **Não portar**; UI e JWT do Processor | — |
| Cobrança / Apps Script / Fase 12 | Fora da v1 ou fase posterior | — |
| GridFS | Substituído por Drive (`driveFileId`) | Média |

O domínio caro do Processor (**extração**) **não se mexe** além do adapter de storage.

---

### 3.3 Organograma de esforço

```mermaid
flowchart TB
  subgraph esforcoA [Esforco Hipotese A]
    A1[Portar extracao e parsers]
    A2[Portar IR Gemini iText]
    A3[Portar Excel e simulador]
    A4[Reconstruir multi-tenant]
    A5[UI React ou reescrever portal]
    A6[Migrar dados Mongo para Supabase]
    A7[Drive ja ok]
    A1 --> A2 --> A3 --> A4 --> A5 --> A6
    A7 -.-> A1
  end
  subgraph esforcoB [Esforco Hipotese B]
    B1[Abstrair storage Drive]
    B2[Migrar GridFS para Drive]
    B3[Embutir motor Python]
    B4[Telas Organizacao Aprovacoes]
    B5[Processar por driveFileId]
    B6[Paridade faltantes fila rollback]
    B7[Extracao ja ok]
    B1 --> B2 --> B3 --> B4 --> B5 --> B6
    B7 -.-> B5
  end
```

Leitura visual: em **A**, o caminho crítico passa por **vários blocos MA** encadeados antes de haver paridade. Em **B**, o caminho crítico é **storage + motor + UI**, com a extração já disponível.

#### Ordem de grandeza de calendário (só planejamento)

| | Hipótese A (app único de verdade) | Hipótese B |
|---|---|---|
| Até MVP “um login + organizar + processar” | ~4–8+ meses (porte da extração) | ~2–4 meses (Fases 0–3) |
| Até paridade operacional LBS | Incluído/alongado no porte | +1–2 meses (Fase 4) |
| Risco de estouro | Alto (parsers + IR + auth) | Médio (Drive API no motor) |

---

### 3.4 Síntese: mais vantajoso / menos oneroso

| Pergunta | Resposta |
|---|---|
| Qual direção é **menos onerosa**? | **B — LLT → PDF Processor** |
| Qual é **mais vantajosa** para o negócio descrito? | **B** (produz “sem upload” + Drive barato sem descartar o Processor) |
| A é inviável? | Não — é **pior custo/benefício** no cenário atual |
| A “barata” (API satélite) resolve? | **Não**, se a meta é uma aplicação só |

**Cinco razões objetivas para B**

1. **O núcleo caro já está no Processor** (produção, Cloud Run, multi-tenant, Gemini, IR, Excel). Movê-lo é o caminho mais caro.
2. **O miolo do LLT é menor e testado de forma isolável** (~2–3k linhas de cérebro + ~470 pytest) frente ao domínio de extração Java.
3. **Drive como storage** é requisito do usuário; em B vira evolução natural do `DocumentStorage`. Em A, ainda assim seria preciso recriar entries/IR fora do Mongo ou manter dois bancos.
4. **O LLT ainda tem gaps operacionais** (portal público, SMTP, Apps Script, validação real em lote). É base frágil para receber um segundo produto maduro.
5. **A só fica “barata” mantendo o Processor como satélite** — o que contradiz o objetivo de unificação.

**Quando A faria sentido (exceções)**

- Decisão estratégica de **abandonar** Cloud Run / Mongo / React e operar só notebook + Drive + Supabase.
- Equipe **exclusivamente** Python e Processor tratado como descartável.
- Escopo reduzido a “só organizar no Drive”, **sem** manter a profundidade atual de extração/IR — o que **não** é o caso.

---

## 4. Organograma funcional unificado (direção B)

```mermaid
mindmap
  root((PDF_Processor_Unificado))
    Ingestao_Drive
      Varredura_01
      Etapas_02_11
      OCR_seletivo
      Cache_leituras
    Organizacao_LLT
      Classificacao
      Unir_fatiar
      Hierarquia_cliente
      Aprovacoes
      Rollback
    Extracao_Processor
      Contracheques
      IRPF
      Informe
      Entries
      Gemini_fallback
    Relatorios
      Faltantes_xlsx
      Excel_consolidado
      Simulador_IR
    Operacao
      Jobs_async
      Execucoes
      Pausa_retomada
    Auth_Tenant
      JWT
      Roles
      Allowlist_evaluator
```

### Perfis (mapeamento conceitual)

| Perfil LLT | Papel | Mapeamento sugerido no Processor |
|---|---|---|
| ADM | Organizar, aprovar, rollback, processar | `SUPER_ADMIN` / `TENANT_ADMIN` + permissões de organização |
| Gestão | Visão geral, faturamento resumido (se portado) | `TENANT_ADMIN` / role gestão |
| Time interno | Clientes, comentários, cálculo | `TENANT_USER` |
| LBS | Consulta clientes / pastas | Role restrita ou `EVALUATOR`-like com allowlist |

---

## 5. Arquitetura alvo — o que fazer (direção B)

### 5.1 Três peças internas, um produto

| Peça | Onde | Responsabilidade |
|---|---|---|
| **Frontend** | `pdfprocessor-frontend` | UI atual + abas Organização, Aprovações, Execuções, Faltantes |
| **API** | `pdfprocessor-api-backend` | Auth, persons, process, orquestração de jobs, `DocumentStorage` |
| **Motor** | Núcleo `src/llt/` adaptado | Varredura, OCR, classificação, unir/fatiar, relatório, aprovações |

### 5.2 Modelo de dados híbrido

| Google Drive | MongoDB |
|---|---|
| Bytes dos PDFs (originais e unificados) | `persons`, `payroll_entries`, rubricas, dados IR extraídos |
| Hierarquia LBS 01–11, xlsx faltantes | Metadados do documento: tipo, status, CPF, anos/meses |
| `Backup_LBS` | `driveFileId`, `drivePath`, `sha256`, `storageProvider` |
| — | `organization_jobs`, logs de execução, aprovações |

### 5.3 Fora da v1 (evitar escopo infinito)

- Reescrever o motor LLT em Java
- Portal Supabase / RLS / Realtime do LLT
- Cobrança R$ 5 / faturamento LBS (avaliar depois)
- Apps Script delta Drive (avaliar depois ou substituir por Drive API watch)
- Fase 12 do LLT (mover cliente entre etapas)

---

## 6. Como fazer (abordagem conceitual — sem código)

### 6.1 Princípios

1. **Produto único na UX** (um login, um front).
2. **Motor Python reutilizado**, não reescrito.
3. **Drive API** como I/O oficial (Cloud Run não monta `G:\`).
4. **Jobs assíncronos** para organização/OCR (horas na 1ª passagem ≠ request HTTP).
5. **Hash SHA-256** como identidade do arquivo (já existe nos dois lados).
6. Extração Java **consome** `driveFileId`; classificação LLT **organiza**; contrato de metadados evita conflito.

### 6.2 Passos lógicos

```mermaid
flowchart LR
  P0[Prova Drive API] --> P1[Storage hibrido]
  P1 --> P2[Motor + telas]
  P2 --> P3[Processar sem upload]
  P3 --> P4[Paridade LLT]
```

| Passo | O quê | Como (conceitual) |
|---|---|---|
| **0** | Prova técnica | Service account lê 1 pasta; baixa 1 PDF; processa sem GridFS; dry-run do motor via API |
| **1** | Storage híbrido | Interface `DocumentStorage`; novos docs no Drive; migração GridFS→Drive; depois limpar `fs.chunks` |
| **2** | Motor no produto | Worker Python escuta `organization_jobs`; telas Organização/Aprovações/Execuções; desacoplar Supabase |
| **3** | Sem upload | Ação “Processar documentação do cliente” lista PDFs elegíveis e enfileira processamento |
| **4** | Paridade | Faltantes, mapear 02–11, fila, rollback, pausa; decidir cobrança/Apps Script |

### 6.3 Classificação em duas camadas

| Camada | Responsável | Uso |
|---|---|---|
| Organização | Motor LLT (regras + confiança) | Nomear, unir, fatiar, faltantes, fila de aprovação |
| Extração | `DocumentTypeDetectionService` + parsers | Rubricas, IR, scores ACCEPT/REVIEW |

Metadado gravado na organização (tipo/ano/mês) pode **sugerir** o tipo na extração; a extração continua soberana para o cálculo.

### 6.4 Upload HTTP residual

Permanece só como **exceção** (documento avulso fora do Drive). O caminho feliz não passa por multipart.

---

## 7. Integrações

```mermaid
flowchart TB
  UI[React] --> API[Spring API]
  API --> Mongo[(MongoDB)]
  API --> DriveAPI[Google Drive API]
  API --> Fila[organization_jobs]
  Motor[Worker Python LLT] --> Fila
  Motor --> DriveAPI
  Motor --> Mongo
  API --> Gemini[Vertex Gemini]
  Motor --> Tess[Tesseract OCR]
```

| Integração | Papel | Notas |
|---|---|---|
| **Google Drive API** | Blob store + hierarquia 01–11 + Backup_LBS | Service account ou OAuth da conta LBS; quotas; paths por tenant |
| **MongoDB Atlas** | Metadados, entries, jobs, auth data | Sem GridFS no alvo; custo de storage cai |
| **Motor Python ↔ API** | Fila de jobs, heartbeat, logs de execução | Contrato estável de comando/resultado |
| **JWT PDF Processor** | Auth único | Mapear perfis LLT → roles |
| **Gemini / Vertex** | Fallback de extração (já existe) | Independente do motor de organização |
| **Tesseract** | OCR no worker | Continua requisito do host do motor |
| **Supabase (LLT)** | Hoje: auth, comandos, realtime | **Desligar por fases** após jobs/UI no Processor |
| **Apps Script** | Delta Drive / e-mails | Opcional na unificação; pode ser substituído depois |
| **Portal HTML LLT** | UI atual do LLT | Não migrar pixel a pixel; recriar fluxos no React |

### Destino dos componentes LLT “de portal”

| Componente LLT | Destino sugerido |
|---|---|
| `interface/` | Substituído pelo React |
| `banco.py` / Supabase | Substituído por Mongo + API |
| `motor.py` / `comandos.py` | Adaptados para jobs Mongo |
| `painel/servidor.py` | Desnecessário no cloud; opcional em notebook de transição |
| Edge `drive-delta` / `resumo-email` | Avaliar na Fase 4 |
| Cobrança / faturamento | Fora da v1 unificada |

---

## 8. Cronograma sugerido (direção B)

> Apenas roadmap documental. Nenhuma fase abaixo está sendo implementada neste levantamento.

| Fase | Foco | Ordem de grandeza | Dependência | Critério de saída |
|---|---|---|---|---|
| **0** | Prova Drive + processar 1 PDF sem GridFS + dry-run motor | 1–2 semanas | — | Contracheque + IR processados só com `driveFileId` |
| **1** | Storage híbrido + migração GridFS→Drive | 2–4 semanas | Fase 0 OK | Novos docs no Drive; job de migração; download/process/delete via Drive |
| **2** | Motor + telas Organização / Aprovações / Execuções | 4–8 semanas | Fase 1 | Simular/Organizar na UI do Processor; jobs no Mongo |
| **3** | Processar documentação direto do Drive | 2–3 semanas | Fase 2 | Fluxo ADM sem upload no caminho feliz |
| **4** | Paridade LLT (faltantes, mapa, fila, rollback, pausa) | 4–8 semanas | Fase 3 | Checklist operacional LBS fechado; decisão cobrança/Apps Script |

**Go / no-go:** ao fim da Fase 0. Se Drive API + processamento sem GridFS falharem por quota, auth ou latência inaceitável, rever storage (ex.: GCS) antes de investir nas Fases 1–4.

**Comparativo:** um cronograma equivalente da Hipótese A até o mesmo MVP seria tipicamente **o dobro ou mais**, por causa do porte da extração/IR/auth.

```mermaid
gantt
  title Roadmap documental unificacao B
  dateFormat YYYY-MM-DD
  axisFormat %b
  section Fundacao
  Fase0_Prova_Drive           :a0, 2026-11-17, 14d
  Fase1_Storage_hibrido       :a1, after a0, 28d
  section Produto
  Fase2_Motor_e_telas         :a2, after a1, 56d
  Fase3_Sem_upload            :a3, after a2, 21d
  section Paridade
  Fase4_Paridade_LLT          :a4, after a3, 56d
```

*(Datas ilustrativas a partir de meados de nov/2026; ajustar ao calendário real da equipe.)*

---

## 9. Riscos e mitigação

| Risco | Direção mais exposta | Mitigação |
|---|---|---|
| Latência ao baixar PDF do Drive a cada process | B (Fase 1–3) | Cache temporário por hash durante o job |
| Quotas / permissões Drive API | B | Service account com escopo mínimo; backoff; métricas |
| Motor ainda acoplado a `G:\` | B | Adapter FS→Drive API na Fase 0/2; não bloquear o desenho no Desktop Sync |
| OCR de lote longo (horas) | Ambas | Worker assíncrono; nunca amarrar a request HTTP |
| Duas engines de classificação divergindo | B | Contrato de metadados; LLT organiza, Java extrai |
| Migração GridFS incompleta | B | Dual-read (`storageProvider`); apagar chunks só após conferência de hash |
| Multi-tenant em Drive compartilhado | B | Prefixo/pasta por tenant + checagem na API |
| Manter dois sistemas “temporariamente” para sempre | A2 / transição B | Prazo explícito para desligar portal Supabase |
| Regressão em rubricas ao portar extração | **A** | Evitar A; se insistir, caracterização massa + golden files |
| Dependência notebook Windows | A (forte) / B (só worker) | Em B, worker pode ir para VM/container com Tesseract |

### Drive no lugar do GridFS — síntese

| Prós | Contras |
|---|---|
| Menor custo Atlas | Latência de download |
| Arquivo “oficial” = pasta LBS | Quotas e auth Drive |
| Elimina upload pós-organização | Sync/API exigem hash e idempotência |
| Backup_LBS já existe | Cloud Run depende de API, não de `G:\` |

**Veredito de storage:** híbrido Drive + Mongo metadados é **boa solução** para este domínio. GCS seria mais simples para Cloud Run, mas **não substitui** a hierarquia operacional no Drive LBS.

---

## 10. Conclusão e checklist de decisão

### Conclusões

1. Unificar LLT e PDF Processor é **viável** e desejável.
2. **Menos oneroso e mais vantajoso:** trazer o LLT para o PDF Processor (**Hipótese B**).
3. **Drive como storage de PDF** (Mongo só metadados/entries) é **recomendado**.
4. Reescrever o motor em Java **não** deve ser o primeiro passo.
5. Levar o Processor para o LLT (**A**) só faz sentido se houver decisão explícita de abandonar a base Java/Cloud Run — o que **não** se sustenta pelo levantamento atual.

### Checklist — pronto para decidir implementar (depois)

- [ ] Concordância com a direção **B**
- [ ] Concordância com storage híbrido Drive
- [ ] Escopo v1: Fases 0–3 (paridade total = Fase 4)
- [ ] Fora da v1: cobrança, Apps Script, Fase 12, reescrita Java do motor
- [ ] Dono técnico do worker Python + conta Drive (service account)
- [ ] Critério go/no-go da Fase 0 aceito pela equipe

### Próximo passo

Este documento é **somente levantamento**. Qualquer implementação (Fase 0 em diante) deve ser um pedido explícito à parte.

---

## Apêndice A — Glossário

| Termo | Significado |
|---|---|
| **LLT** | Lucas Legal Tech — organização documental no Drive |
| **Complementar** | Documentação de cliente já cadastrado (CPF) |
| **Dry-run / Simular** | Classifica/planeja sem mover arquivos |
| **GridFS** | Storage de arquivos binários no MongoDB |
| **driveFileId** | ID do arquivo no Google Drive (referência no Mongo) |
| **Motor** | Processo que executa organização/OCR em background |
| **Hipótese A** | Levar PDF Processor → LLT |
| **Hipótese B** | Trazer LLT → PDF Processor |
| **Storage híbrido** | Bytes no Drive; metadados/entries no Mongo |

## Apêndice B — Referências

### LegalTech
- `D:\dev\projects\LegalTech\docs\VISAO_GERAL.md`
- `D:\dev\projects\LegalTech\docs\regras.md`
- `D:\dev\projects\LegalTech\docs\PLANO.md`
- `D:\dev\projects\LegalTech\docs\TAREFAS.md`
- `D:\dev\projects\LegalTech\src\llt\` (em especial `leitura`, `classificacao`, `organizacao`, `execucao`, `regras`)

### PDF Processor
- `docs/02-arquitetura/002 - ARCHITECTURE.md`
- `docs/03-banco-de-dados/001 - MODELAGEM_MONGO.md`
- `docs/04-api-referencia/004 - API_2_UPLOAD.md`
- `docs/04-api-referencia/005 - API_3_PROCESS_DOCUMENT.md`
- `docs/10-planejamento/README.md` (índice desta pasta)

## Apêndice C — Matriz resumida A vs B (folha de decisão)

| Critério | A | B | Vencedor |
|---|---|---|---|
| Menor esforço total | | X | B |
| Menor risco à extração em produção | | X | B |
| Alinhamento a Drive + sem upload | parcial | X | B |
| Partida nativa nas etapas 01–11 | X | | A (só na partida) |
| Auth / multi-tenant maduro | | X | B |
| Tempo até MVP unificado | | X | B |
| “Um app” sem satélite escondido | difícil | X | B |
| **Veredito geral** | | **X** | **B** |

## Apêndice D — Sequência alvo ponta a ponta (B)

```mermaid
sequenceDiagram
  participant ADM as ADM_UI
  participant API as Spring_API
  participant Motor as Motor_LLT
  participant Drive as Google_Drive
  participant Mongo as Mongo_DB

  ADM->>API: Organizar ou Simular
  API->>Mongo: cria organization_job
  Motor->>Mongo: reserva job
  Motor->>Drive: varre classifica une move
  Motor->>Mongo: metadados driveFileId faltantes
  ADM->>API: Processar cliente
  API->>Drive: download por driveFileId
  API->>API: extrai entries IR
  API->>Mongo: payroll_entries PROCESSED
```
