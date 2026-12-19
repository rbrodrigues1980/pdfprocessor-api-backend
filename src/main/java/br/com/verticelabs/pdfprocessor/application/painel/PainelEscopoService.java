package br.com.verticelabs.pdfprocessor.application.painel;

import br.com.verticelabs.pdfprocessor.domain.exceptions.ForbiddenOperationException;
import br.com.verticelabs.pdfprocessor.domain.model.Tenant;
import br.com.verticelabs.pdfprocessor.domain.repository.TenantRepository;
import br.com.verticelabs.pdfprocessor.infrastructure.security.ReactiveSecurityContextHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class PainelEscopoService {

    public static final Set<String> TENANTS_SEED = Set.of("Empresa Teste LTDA", "Empresa Demo S.A.");

    private final TenantRepository tenantRepository;

    /**
     * Carteira inteira, fora os tenants de seed. Usado pelo lote da meia-noite, sem usuário logado.
     */
    public Mono<PainelEscopo> escopoCarteira() {
        return tenantRepository.findAll()
                .filter(this::seed)
                .map(Tenant::getId)
                .collectList()
                .map(ids -> new PainelEscopo(true, ids));
    }

    public Mono<PainelEscopo> escopo() {
        return ReactiveSecurityContextHelper.isEvaluator()
                .flatMap(avaliador -> {
                    if (Boolean.TRUE.equals(avaliador)) {
                        return Mono.error(new ForbiddenOperationException("Avaliador não acessa o painel executivo"));
                    }
                    return ReactiveSecurityContextHelper.isSuperAdmin();
                })
                .flatMap(superAdmin -> {
                    if (Boolean.TRUE.equals(superAdmin)) {
                        return tenantRepository.findAll()
                                .filter(this::seed)
                                .map(Tenant::getId)
                                .collectList()
                                .map(ids -> new PainelEscopo(true, ids));
                    }
                    return ReactiveSecurityContextHelper.getTenantId()
                            .flatMap(id -> "GLOBAL".equals(id)
                                    ? Mono.just(new PainelEscopo(true, List.of()))
                                    : tenantRepository.findById(id)
                                            .filter(tenant -> !seed(tenant))
                                            .map(tenant -> new PainelEscopo(false, List.of(tenant.getId())))
                                            .defaultIfEmpty(new PainelEscopo(false, List.of())))
                            .defaultIfEmpty(new PainelEscopo(false, List.of()));
                });
    }

    private boolean seed(Tenant tenant) {
        return tenant != null && tenant.getNome() != null && TENANTS_SEED.contains(tenant.getNome());
    }
}
