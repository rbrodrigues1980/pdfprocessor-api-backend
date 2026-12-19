package br.com.verticelabs.pdfprocessor.infrastructure.mongodb;

import br.com.verticelabs.pdfprocessor.domain.model.EstudoResumoAno;
import br.com.verticelabs.pdfprocessor.domain.repository.EstudoResumoAnoRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;

@Component
@RequiredArgsConstructor
public class MongoEstudoResumoAnoRepositoryAdapter implements EstudoResumoAnoRepository {

    private final ReactiveMongoTemplate mongoTemplate;

    @Override
    public Mono<EstudoResumoAno> save(EstudoResumoAno linha) {
        return mongoTemplate.save(linha);
    }

    @Override
    public Mono<Void> deleteByPersonId(String personId) {
        return mongoTemplate.remove(
                        Query.query(Criteria.where("personId").is(personId)),
                        EstudoResumoAno.class)
                .then();
    }

    @Override
    public Mono<Void> deleteByPersonIdAndAnoCalendarioNotIn(String personId, Collection<Integer> anosMantidos) {
        Criteria criteria = Criteria.where("personId").is(personId);
        if (anosMantidos != null && !anosMantidos.isEmpty()) {
            criteria = criteria.and("anoCalendario").nin(anosMantidos);
        }
        return mongoTemplate.remove(Query.query(criteria), EstudoResumoAno.class).then();
    }

    @Override
    public Flux<EstudoResumoAno> findByPersonId(String personId) {
        return mongoTemplate.find(
                Query.query(Criteria.where("personId").is(personId)),
                EstudoResumoAno.class);
    }

    @Override
    public Flux<EstudoResumoAno> findComPrincipalESelicForaDoMes(LocalDate inicioMes, LocalDate fimMes) {
        Criteria foraDoMes = new Criteria().orOperator(
                Criteria.where("dataPagamentoSelic").is(null),
                Criteria.where("dataPagamentoSelic").lt(inicioMes),
                Criteria.where("dataPagamentoSelic").gt(fimMes));
        Criteria filtro = new Criteria().andOperator(
                Criteria.where("principal").gt(BigDecimal.ZERO),
                foraDoMes);
        return mongoTemplate.find(Query.query(filtro), EstudoResumoAno.class);
    }
}
