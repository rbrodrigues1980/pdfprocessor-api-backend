package br.com.verticelabs.pdfprocessor.infrastructure.pdf;

import br.com.verticelabs.pdfprocessor.domain.model.Rubrica;
import br.com.verticelabs.pdfprocessor.domain.repository.RubricaRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("RubricaValidator - exigirCodigoEDescricao")
class RubricaValidatorTest {

    @Mock
    private RubricaRepository rubricaRepository;

    @InjectMocks
    private RubricaValidator rubricaValidator;

    @Test
    @DisplayName("Flag true: aceita quando código e descrição cadastrada batem")
    void aceitaComFlagEDescricaoCorreta() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("3396")
                .descricao("REP TAXA ADMINISTRATIVA BUA NOVO PLANO")
                .ativo(true)
                .exigirCodigoEDescricao(true)
                .build();
        when(rubricaRepository.findByCodigo("3396")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "3396", "REP TAXA ADMINISTRATIVA BUA NOVO PLANO"))
                .expectNext(rubrica)
                .verifyComplete();
    }

    @Test
    @DisplayName("Flag true: rejeita quando descrição diverge da cadastrada")
    void rejeitaComFlagEDescricaoDivergente() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("3396")
                .descricao("REP TAXA ADMINISTRATIVA BUA NOVO PLANO")
                .ativo(true)
                .exigirCodigoEDescricao(true)
                .build();
        when(rubricaRepository.findByCodigo("3396")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "3396", "REP TAXA ADMINISTRATIVA BUA"))
                .verifyComplete();
    }

    @Test
    @DisplayName("4432: aceita descrição cadastrada (pós-migração)")
    void aceita4432ComDescricaoCadastrada() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("4432")
                .descricao("FUNCEF CONTR. EQUACIONAMENTO2 SALDADO")
                .ativo(true)
                .exigirCodigoEDescricao(true)
                .build();
        when(rubricaRepository.findByCodigo("4432")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "4432", "FUNCEF CONTR. EQUACIONAMENTO2 SALDADO"))
                .expectNext(rubrica)
                .verifyComplete();
    }

    @Test
    @DisplayName("4432: rejeita descrição diferente da cadastrada")
    void rejeita4432ComDescricaoDivergente() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("4432")
                .descricao("FUNCEF CONTR. EQUACIONAMENTO2 SALDADO")
                .ativo(true)
                .exigirCodigoEDescricao(true)
                .build();
        when(rubricaRepository.findByCodigo("4432")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "4432", "FUNCEF CONTRIB EQU SALDADO 02"))
                .verifyComplete();
    }

    @Test
    @DisplayName("4436: aceita quando código e descrição batem")
    void aceita4436ComDescricaoCorreta() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("4436")
                .descricao("FUNCEF CONTRIB EQU SALDADO 02 GRT NATAL")
                .ativo(true)
                .exigirCodigoEDescricao(true)
                .build();
        when(rubricaRepository.findByCodigo("4436")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "4436", "FUNCEF CONTRIB EQU SALDADO 02 GRT NATAL"))
                .expectNext(rubrica)
                .verifyComplete();
    }

    @Test
    @DisplayName("4436: rejeita quando descrição diverge")
    void rejeita4436ComDescricaoDivergente() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("4436")
                .descricao("FUNCEF CONTRIB EQU SALDADO 02 GRT NATAL")
                .ativo(true)
                .exigirCodigoEDescricao(true)
                .build();
        when(rubricaRepository.findByCodigo("4436")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "4436", "FUNCEF CONTR. EQUACIONAMENTO2 SALDADO"))
                .verifyComplete();
    }

    @Test
    @DisplayName("Flag false/null: valida só por código (descrição não obriga)")
    void outrasRubricasSoPorCodigo() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("4482")
                .descricao("CONTRIBUIÇÃO EXTRAORDINÁRIA ABONO ANUAL 2015")
                .ativo(true)
                .exigirCodigoEDescricao(false)
                .build();
        when(rubricaRepository.findByCodigo("4482")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "4482", "QUALQUER TEXTO EXTRAIDO"))
                .expectNext(rubrica)
                .verifyComplete();
    }

    @Test
    @DisplayName("Flag null: trata como false e aceita qualquer descrição")
    void flagNullAceitaQualquerDescricao() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("4482")
                .descricao("CONTRIBUIÇÃO EXTRAORDINÁRIA ABONO ANUAL 2015")
                .ativo(true)
                .exigirCodigoEDescricao(null)
                .build();
        when(rubricaRepository.findByCodigo("4482")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "4482", "TEXTO DIFERENTE"))
                .expectNext(rubrica)
                .verifyComplete();
    }

    @Test
    @DisplayName("Flag true: aceita com variação de espaços/caixa")
    void aceitaComNormalizacao() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("3396")
                .descricao("REP TAXA ADMINISTRATIVA BUA NOVO PLANO")
                .ativo(true)
                .exigirCodigoEDescricao(true)
                .build();
        when(rubricaRepository.findByCodigo("3396")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "3396", "  rep taxa administrativa bua novo plano  "))
                .expectNext(rubrica)
                .verifyComplete();
    }

    @Test
    @DisplayName("4326: aceita IMPOSTO RENDA ACAO JUDICIAL")
    void aceita4326ComDescricaoDoContracheque() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("4326")
                .descricao("IMPOSTO RENDA ACAO JUDICIAL")
                .ativo(true)
                .exigirCodigoEDescricao(true)
                .build();
        when(rubricaRepository.findByCodigo("4326")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "4326", "IMPOSTO RENDA ACAO JUDICIAL"))
                .expectNext(rubrica)
                .verifyComplete();
    }

    @Test
    @DisplayName("4326: rejeita homônima com o mesmo código")
    void rejeita4326ComDescricaoDivergente() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("4326")
                .descricao("IMPOSTO RENDA ACAO JUDICIAL")
                .ativo(true)
                .exigirCodigoEDescricao(true)
                .build();
        when(rubricaRepository.findByCodigo("4326")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "4326", "IMPOSTO DE RENDA RETIDO NA FONTE"))
                .verifyComplete();
    }

    @Test
    @DisplayName("4426: aceita IR AB. AN. FUNCEF AC. JUDIC")
    void aceita4426ComDescricaoDoContracheque() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("4426")
                .descricao("IR AB. AN. FUNCEF AC. JUDIC")
                .ativo(true)
                .exigirCodigoEDescricao(true)
                .build();
        when(rubricaRepository.findByCodigo("4426")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "4426", "ir ab. an. funcef ac. judic"))
                .expectNext(rubrica)
                .verifyComplete();
    }

    @Test
    @DisplayName("4426: rejeita homônima com o mesmo código")
    void rejeita4426ComDescricaoDivergente() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("4426")
                .descricao("IR AB. AN. FUNCEF AC. JUDIC")
                .ativo(true)
                .exigirCodigoEDescricao(true)
                .build();
        when(rubricaRepository.findByCodigo("4426")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "4426", "IR SOBRE ABONO ANUAL"))
                .verifyComplete();
    }

    @Test
    @DisplayName("4327: aceita IMPOSTO DE RENDA - DEP JUDICIAL")
    void aceita4327ComDescricaoDoContracheque() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("4327")
                .descricao("IMPOSTO DE RENDA - DEP JUDICIAL")
                .ativo(true)
                .exigirCodigoEDescricao(true)
                .build();
        when(rubricaRepository.findByCodigo("4327")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "4327", "IMPOSTO DE RENDA - DEP JUDICIAL"))
                .expectNext(rubrica)
                .verifyComplete();
    }

    @Test
    @DisplayName("4327: rejeita homônima com o mesmo código")
    void rejeita4327ComDescricaoDivergente() {
        Rubrica rubrica = Rubrica.builder()
                .codigo("4327")
                .descricao("IMPOSTO DE RENDA - DEP JUDICIAL")
                .ativo(true)
                .exigirCodigoEDescricao(true)
                .build();
        when(rubricaRepository.findByCodigo("4327")).thenReturn(Mono.just(rubrica));

        StepVerifier.create(rubricaValidator.validateRubrica(
                        "4327", "IMPOSTO DE RENDA"))
                .verifyComplete();
    }
}
