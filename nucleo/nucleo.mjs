// Núcleo do robô: decisão pura, sem rede. O app Android faz as chamadas à
// Binance e chama estas funções. Reusa o motor do Spot Lab sem alterações.
import {analyze,parseKlines,newWallet,buy,manage,manageSignalExit,TIMEFRAMES} from './motor/engine.mjs';
import {dimensionar,podeEntrar,zerarDia,arredondarPasso} from './travas.mjs';
import {runBacktest} from './motor/backtest.mjs';
import {avaliarNoticias,FEEDS} from './noticias.mjs';
export {avaliarNoticias};
export const feeds = () => FEEDS;

export const ESTRATEGIAS = [['structure','Combinado estrutural'],['continuation','Continuação'],['range','Lateralidade'],['turn','Reversão estrutural'],['master','Master'],['reversal','Reversão'],['hybrid','Híbrido']];

/** Time Machine: testa as 7 estratégias nas velas passadas, sem mexer na conta. */
export function estudar(linhas, linhas5m, cfg, agora) {
  const ms = TIMEFRAMES[cfg.tempoGrafico];
  const velas = parseKlines(linhas).filter(c => c.end < agora).map(c => ({...c, confirmed: true}));
  const sessao = parseKlines(linhas5m).filter(c => c.end < agora).map(c => ({...c, confirmed: true}));
  const resultados = [];
  for (const [estrategia, nome] of ESTRATEGIAS) {
    try {
      const r = runBacktest(velas, sessao, {strategy: estrategia, intervalMs: ms, timeframe: cfg.tempoGrafico,
        maxHoldMs: (cfg.tempoMaximoPosicaoSeg || 0) * 1000, closeDay: false, cooldownMs: (cfg.pausaEntreTradesSeg || 0) * 1000}, agora);
      const st = r.stats;
      resultados.push({estrategia, nome, trades: st.closed, acerto: st.winRate, resultado: st.realized, custos: st.costs,
        piorQueda: st.maxDrawdown, porTrade: st.expectancy, fatorLucro: st.profitFactor, sinais: r.signals, inicio: r.start, fim: r.end, velas: r.bars});
    } catch (e) { resultados.push({estrategia, nome, erro: e.message}); }
  }
  return {resultados, simbolo: cfg.simbolo, tempoGrafico: cfg.tempoGrafico, em: agora,
    aviso: 'Carteira fictícia de 1.000 com ordens de até 50 e risco de 5 por trade. Resultado passado não garante o futuro.'};
}

export function estadoNovo() {
  return {carteiraMotor: newWallet(), posicao: null, dia: null, travadoHoje: false, ultimoMotivo: 'Aguardando início.', preco: 0, setup: '', veredito: ''};
}

export function validarConfig(c) {
  const erros = [];
  if (!['testnet', 'real'].includes(c.conta)) erros.push('Conta inválida.');
  if (c.conta === 'real' && c.confirmoReal !== true) erros.push('Marque a confirmação da conta real.');
  if (!(TIMEFRAMES[c.tempoGrafico] >= 60000)) erros.push('Tempo gráfico inválido.');
  if (!/^[A-Z0-9]{5,20}$/.test(c.simbolo || '')) erros.push('Símbolo inválido.');
  for (const k of ['perdaMaximaPorTrade', 'perdaMaximaPorDia', 'valorMaximoPorOrdem', 'maximoTradesPorDia'])
    if (!(Number(c.travas?.[k]) > 0)) erros.push(`Trava ${k} precisa ser maior que zero.`);
  if (c.noticias && !['desligado', 'bloquear', 'sair'].includes(c.noticias.modo)) erros.push('Modo de notícias inválido.');
  return erros;
}

// Um ciclo: recebe dados de mercado, devolve estado novo e ações a executar.
// mercado = {velas: linhas cruas da Binance, velas5m, preco, regras}
export function ciclo(estado, mercado, cfg, agora) {
  const ms = TIMEFRAMES[cfg.tempoGrafico], travas = cfg.travas, acoes = [];
  const velas = parseKlines(mercado.velas).map(c => c.end < agora - 2000 ? {...c, confirmed: true} : c).filter(c => c.time <= agora);
  const sessao = parseKlines(mercado.velas5m).filter(c => c.end < agora - 2000).map(c => ({...c, confirmed: true}));
  const preco = Number(mercado.preco);
  if (!(preco > 0) || velas.length < 80) { estado.ultimoMotivo = 'Dados insuficientes da Binance.'; return {estado, acoes}; }
  const rel = {...analyze(velas, agora, {intrabar: true, strategy: cfg.estrategia, strict: false, news: false,
    intervalMs: ms, sessionCandles: sessao, sessionIntervalMs: 300000}), timeframe: cfg.tempoGrafico};
  estado.preco = preco; estado.setup = rel.setup || 'Nenhum'; estado.veredito = rel.verdict || '';
  zerarDia(estado, agora);
  const m = estado.carteiraMotor, tempo = {maxHoldMs: (cfg.tempoMaximoPosicaoSeg || 0) * 1000, closeDay: false};

  if (estado.posicao) {
    const p = estado.posicao;
    manage(m, preco, agora, tempo); manageSignalExit(m, preco, rel, agora, ms);
    const aberta = (preco - p.entrada) * p.qtd;
    let motivo = null;
    if (preco <= p.stop) motivo = 'Stop';
    else if (preco >= p.alvo) motivo = 'Alvo';
    else if (aberta <= -travas.perdaMaximaPorTrade) motivo = 'Perda máxima por trade';
    else if (estado.dia.resultado + aberta <= -travas.perdaMaximaPorDia) motivo = 'Perda máxima do dia';
    else if (!m.qty) motivo = m.trades.at(-1)?.reason || 'Saída do motor';
    else if (mercado.noticias?.sair && mercado.noticias.alertaEm > p.em) motivo = 'Notícia negativa: ' + mercado.noticias.alertaTitulo.slice(0, 90);
    if (motivo) acoes.push({tipo: 'VENDER', qtd: p.qtd, motivo});
    estado.ultimoMotivo = motivo ? 'Vendendo: ' + motivo : `Em posição • resultado aberto ${aberta.toFixed(2)}`;
    return {estado, acoes};
  }

  if (m.qty) { m.qty = 0; m.entry = 0; }
  if (mercado.noticias?.bloquear) { estado.ultimoMotivo = 'Entradas pausadas por notícia: ' + mercado.noticias.motivo; return {estado, acoes}; }
  const pode = podeEntrar(estado, travas, agora);
  if (!pode.ok) { estado.ultimoMotivo = pode.motivo; return {estado, acoes}; }
  const copia = JSON.stringify(m);
  if (buy(m, preco, rel, agora, {cooldownMs: (cfg.pausaEntreTradesSeg || 0) * 1000, intervalMs: ms})) {
    const tam = dimensionar({preco, stop: m.stop, travas, regras: mercado.regras});
    if (!tam.ok) { estado.carteiraMotor = JSON.parse(copia); estado.ultimoMotivo = `Sinal ${rel.setup} ignorado: ${tam.motivo}`; return {estado, acoes}; }
    estado.pendente = {stop: m.stop, alvo: m.target, setup: rel.setup, copia};
    acoes.push({tipo: 'COMPRAR', qtd: tam.qtd, setup: rel.setup, stop: m.stop, alvo: m.target, perdaNoStop: tam.perdaNoStop, decidiu: tam.decidiu});
    estado.ultimoMotivo = 'Comprando: ' + rel.setup;
  } else estado.ultimoMotivo = rel.reason || 'Sem sinal.';
  return {estado, acoes};
}

// fill = resposta da ordem a mercado da Binance (newOrderRespType FULL)
export function aposCompra(estado, fill, agora) {
  const qtd = Number(fill.executedQty), total = Number(fill.cummulativeQuoteQty), p = estado.pendente;
  estado.posicao = {qtd, entrada: total / qtd, custo: total, stop: p.stop, alvo: p.alvo, em: agora, setup: p.setup};
  estado.pendente = null; zerarDia(estado, agora); estado.dia.trades++;
  return {estado, msg: `COMPRA ${qtd} a ${(total / qtd).toFixed(2)} • ${p.setup} • stop ${p.stop.toFixed(2)} • alvo ${p.alvo.toFixed(2)}`};
}
export function compraFalhou(estado) {
  if (estado.pendente) estado.carteiraMotor = JSON.parse(estado.pendente.copia);
  estado.pendente = null; return {estado};
}
export function aposVenda(estado, fill, motivo, travas, agora) {
  const p = estado.posicao, qtd = Number(fill.executedQty), total = Number(fill.cummulativeQuoteQty);
  const resultado = total - p.custo * (qtd / p.qtd);
  zerarDia(estado, agora); estado.dia.resultado += resultado; estado.posicao = null;
  estado.historico = [...(estado.historico || []), {em: agora, setup: p.setup, entrada: p.entrada, saida: total / qtd, qtd, resultado, motivo}].slice(-200);
  if (estado.dia.resultado <= -travas.perdaMaximaPorDia) estado.travadoHoje = true;
  return {estado, msg: `VENDA ${qtd} a ${(total / qtd).toFixed(2)} • ${motivo} • ${resultado >= 0 ? '+' : ''}${resultado.toFixed(2)} • hoje ${estado.dia.resultado.toFixed(2)}`};
}
export function qtdVenda(estado, livre, passo) { return arredondarPasso(Math.min(estado.posicao?.qtd || 0, livre), passo); }
export function semPosicao(estado) { estado.posicao = null; return {estado}; }
