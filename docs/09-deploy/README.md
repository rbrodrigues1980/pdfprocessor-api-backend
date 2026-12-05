# 09 — Deploy

> Guias de deploy e configuração de infraestrutura em produção.

---

## Documentos nesta seção

| Documento | Descrição |
|-----------|-----------|
| [001 - DEPLOY_GOOGLE_CLOUD_RUN.md](./001%20-%20DEPLOY_GOOGLE_CLOUD_RUN.md) | **Guia completo de deploy no Google Cloud Run.** Cobre: alterações no código (application.yml, Dockerfile, SecurityConfig), configuração no Cloud Console, CI/CD com GitHub, otimização de build com Kaniko cache, troubleshooting, estratégia de logging e checklists de verificação. |
| [002 - MIGRACAO_GCP_ORIGIUM.md](./002%20-%20MIGRACAO_GCP_ORIGIUM.md) | **Migração da conta pessoal para o projeto `origium-consultoria`.** Sobe Cloud Run, Cloud Build, Artifact Registry e Vertex AI na Origium em paralelo. O ambiente em `rrr-software-solutions` segue no ar até o corte definitivo. |

---

## Checklist rápido de deploy

1. Configurar variáveis de ambiente (MongoDB URI, Gemini API Key, JWT Secret)
2. Verificar Dockerfile e build do projeto
3. Configurar Cloud Run no Google Cloud Console
4. Configurar CI/CD com GitHub Actions
5. Validar logs e health check após deploy

Para sair da conta pessoal e publicar em `origium-consultoria`, siga [002 - MIGRACAO_GCP_ORIGIUM.md](./002%20-%20MIGRACAO_GCP_ORIGIUM.md).

---

[← Voltar ao índice](../README.md)
