package br.com.verticelabs.pdfprocessor.application.painel;

import org.springframework.data.mongodb.core.query.Criteria;

import java.util.List;

/**
 * Super admin vê a carteira inteira, inclusive clientes em GLOBAL, e deixa de fora os tenants de seed.
 * Usuário de um tenant vê só o próprio tenant.
 */
public record PainelEscopo(boolean carteiraInteira, List<String> tenantIds) {

    public boolean semAcesso() {
        return !carteiraInteira && (tenantIds == null || tenantIds.isEmpty());
    }

    public Criteria criterioTenant() {
        if (carteiraInteira) {
            if (tenantIds == null || tenantIds.isEmpty()) {
                return null;
            }
            return Criteria.where("tenantId").nin(tenantIds);
        }
        return Criteria.where("tenantId").in(tenantIds == null ? List.of() : tenantIds);
    }
}
