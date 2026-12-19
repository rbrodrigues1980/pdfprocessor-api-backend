package br.com.verticelabs.pdfprocessor.domain.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Uma linha do Resumo Geral já calculada, por cliente e ano-calendário.
 * Os valores de dinheiro são cópia da montagem; o painel só soma esta collection.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "estudo_resumo_ano")
public class EstudoResumoAno {

    @Id
    private String id;

    private String tenantId;
    private String personId;
    private String cpf;
    private String nome;
    private Integer anoCalendario;

    private BigDecimal valorDeclaracao;
    private BigDecimal valorSimulacao;
    private BigDecimal principal;
    private BigDecimal selicAcumulada;
    private BigDecimal valorCorrecao;
    private BigDecimal principalMaisCorrecao;
    private String observacao;
    private String origemValorDeclaracao;
    private String origemValorSimulacao;
    private LocalDate dataVencimento;
    private LocalDate dataPagamentoSelic;

    private BigDecimal percentualFracao;
    private BigDecimal percentualExibicao;
    private BigDecimal honorariosAno;
    private BigDecimal liquidoAno;

    private String empresaId;
    private String empresaSigla;
    private String empresaNome;
    private String tipoDeclaracao;
    private String tipoTributacao;
    private boolean fallbackPdf;
    private boolean ajusteManual;
    private String status;
    private Boolean validado;
    private Boolean ativo;
    private Instant calculadoEm;
}
