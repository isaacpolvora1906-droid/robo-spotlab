// Núcleo do robô para IQ Option (opções binárias turbo, 1 a 5 minutos).
// Usa o motor do Spot Lab: sinal de compra no gráfico normal = CALL;
// sinal de compra no gráfico invertido (1/preço) = PUT.
import {analyze,TIMEFRAMES} from './motor/engine.mjs';

export const ATIVOS = [
  ['EURUSD-OTC', 76], ['EURUSD', 1], ['GBPUSD-OTC', 81], ['GBPUSD', 5], ['USDJPY-OTC', 85], ['USDJPY', 6],
  ['EURJPY-OTC', 79], ['EURJPY', 4], ['EURGBP-OTC', 77], ['EURGBP', 2], ['AUDCAD-OTC', 86], ['AUDCAD', 7],
  ['AUDUSD', 99], ['USDCHF', 72], ['NZDUSD-OTC', 80],
];
export const TEMPOS = {'1m': 60, '5m': 300, '15m': 900};
export const ESTRATEGIAS = [['structure','Combinado estrutural'],['continuation','Continuação'],['range','Lateralidade'],['turn','Reversão estrutural'],['master','Master'],['reversal','Reversão'],['hybrid','Híbrido']];

export function estadoNovo() {
  return {operacao: null, dia: null, travadoHoje: false, ultimoCandle: 0, ultimaSaidaEm: 0, ultimoMotivo: 'Aguardando início.', preco: 0, setup: '', payout: 0, historico: []};
}

export function validarConfig(c) {
  const e = [];
  if (!['treino', 'real'].includes(c.conta)) e.push('Conta inválida.');
  if (c.conta === 'real' && c.confirmoReal !== true) e.push('Marque a confirmação da conta real.');
  if (!ATIVOS.some(([n, id]) => n === c.ativo && id === c.ativoId)) e.push('Ativo inválido.');
  if (!TEMPOS[c.tempoGrafico]) e.push('Tempo gráfico deve ser 1m, 5m ou 15m.');
  if (!(c.expiracaoMin >= 1 && c.expiracaoMin <= 5 && Number.isInteger(c.expiracaoMin))) e.push('Expiração deve ser de 1 a 5 minutos.');
  if (!(c.valorOperacao >= 1)) e.push('Valor por operação mínimo é 1.');
  if (!(c.payoutMinimo >= 0 && c.payoutMinimo < 1)) e.push('Payout mínimo inválido.');
  const t = c.travas || {};
  for (const k of ['perdaMaximaPorDia', 'valorMaximoPorOrdem', 'maximoTradesPorDia']) if (!(Number(t[k]) > 0)) e.push(`Trava ${k} precisa ser maior que zero.`);
  if (c.valorOperacao > t.valorMaximoPorOrdem) e.push('O valor por operação passa do valor máximo por ordem.');
  if (c.valorOperacao > t.perdaMaximaPorDia) e.push('O valor por operação passa da perda máxima do dia.');
  if (!ESTRATEGIAS.some(([id]) => id === c.estrategia)) e.push('Estratégia inválida.');
  return e;
}

/** Velas da IQ Option ({from,to,open,close,min,max,volume} em segundos) para o formato do motor. */
export function converterVelas(lista, tamanhoSeg) {
  const ms = tamanhoSeg * 1000;
  return (lista || []).map(v => {
    const time = Number(v.from) * 1000, o = +v.open, c = +v.close, h = +v.max, l = +v.min, vol = Math.max(+v.volume || 0, 1);
    return {time, end: time + ms - 1, o, c, h: Math.max(h, o, c), l: Math.min(l, o, c), v: vol, q: vol * c, buy: vol * (c >= o ? 0.6 : 0.4)};
  }).filter(x => [x.time, x.o, x.c, x.h, x.l].every(Number.isFinite) && x.l > 0)
    .sort((a, b) => a.time - b.time)
    .filter((x, i, a) => i === 0 || x.time !== a[i - 1].time);
}

/** Espelha o gráfico (1/preço): alta vira baixa. */
export function inverter(velas) {
  return velas.map(x => ({...x, o: 1 / x.o, c: 1 / x.c, h: 1 / x.l, l: 1 / x.h, q: x.v / x.c, buy: x.v - x.buy}));
}

function marcarFechadas(velas, agora) { return velas.map(x => x.end < agora - 1000 ? {...x, confirmed: true} : x); }

/** Lê o motor nas duas direções. */
export function sinal(velas, sessao, cfg, agora) {
  const ms = TIMEFRAMES[cfg.tempoGrafico];
  const op = {intrabar: true, strategy: cfg.estrategia, strict: false, news: false, intervalMs: ms, sessionIntervalMs: 300000};
  const vs = marcarFechadas(velas, agora), ss = marcarFechadas(sessao, agora).filter(x => x.confirmed);
  const alta = analyze(vs, agora, {...op, sessionCandles: ss});
  const baixa = analyze(inverter(vs), agora, {...op, sessionCandles: inverter(ss)});
  const call = !!alta.eligible, put = !!baixa.eligible;
  const direcao = call && !put ? 'call' : put && !call ? 'put' : null;
  const r = direcao === 'call' ? alta : direcao === 'put' ? baixa : null;
  return {direcao, setup: r?.setup || 'Nenhum', candle: r?.candle ?? alta.candle,
    motivo: direcao ? `${direcao === 'call' ? 'ALTA' : 'BAIXA'}: ${r.setup}` : call && put ? 'Sinais nas duas direções: fora.' : (alta.reason || 'Sem sinal.'),
    leitura: alta.verdict || ''};
}

export function zerarDia(estado, agora) {
  const d = new Date(agora).toISOString().slice(0, 10);
  if (estado.dia?.data !== d) { estado.dia = {data: d, resultado: 0, trades: 0, ganhos: 0, perdas: 0}; estado.travadoHoje = false; }
}

export function podeOperar(estado, cfg, agora) {
  zerarDia(estado, agora);
  const t = cfg.travas, valor = Math.min(cfg.valorOperacao, t.valorMaximoPorOrdem);
  if (estado.operacao) return {ok: false, motivo: 'Operação em andamento.'};
  if (estado.travadoHoje) return {ok: false, motivo: 'Perda máxima do dia atingida. Volta amanhã (00h UTC).'};
  if (estado.dia.trades >= t.maximoTradesPorDia) return {ok: false, motivo: 'Máximo de operações do dia atingido.'};
  if (estado.dia.resultado - valor < -t.perdaMaximaPorDia) return {ok: false, motivo: 'Mais uma perda estouraria a perda máxima do dia.'};
  if (agora < (estado.ultimaSaidaEm || 0) + (cfg.pausaEntreTradesSeg || 0) * 1000) return {ok: false, motivo: 'Pausa entre operações.'};
  return {ok: true, valor};
}

/**
 * Um ciclo sem operação aberta.
 * mercado = {velas: [velas IQ], sessao: [velas IQ 5m], payout: 0..1, aberto: bool, noticias}
 */
export function ciclo(estado, mercado, cfg, agora) {
  const acoes = [];
  const velas = converterVelas(mercado.velas, TEMPOS[cfg.tempoGrafico]);
  const sessao = converterVelas(mercado.sessao, 300);
  estado.preco = velas.at(-1)?.c || 0; estado.payout = mercado.payout || 0;
  const sai = m => { estado.ultimoMotivo = m; return {estado, acoes}; };
  if (velas.length < 80) return sai('Poucas velas recebidas da IQ Option.');
  const pode = podeOperar(estado, cfg, agora);
  if (!pode.ok) return sai(pode.motivo);
  if (mercado.aberto === false) return sai('Ativo fechado para opções turbo agora.');
  if (!(estado.payout >= cfg.payoutMinimo)) return sai(`Payout ${(estado.payout * 100).toFixed(0)}% abaixo do mínimo de ${(cfg.payoutMinimo * 100).toFixed(0)}%.`);
  if (mercado.noticias?.bloquear) return sai('Pausado por notícia: ' + mercado.noticias.motivo);
  const s = sinal(velas, sessao, cfg, agora);
  estado.setup = s.setup;
  if (!s.direcao) return sai(s.motivo);
  if (s.candle === estado.ultimoCandle) return sai('Já operou neste candle; aguardando o próximo.');
  estado.pendente = {direcao: s.direcao, setup: s.setup, candle: s.candle, valor: pode.valor};
  acoes.push({tipo: 'OPERAR', direcao: s.direcao, valor: pode.valor, expiracaoMin: cfg.expiracaoMin, setup: s.setup});
  return sai('Abrindo ' + s.motivo);
}

/** Horário de expiração turbo como a plataforma calcula (múltiplos de minuto, >30 s de folga). */
export function expiracaoTurbo(servidorSeg, minutos) {
  const base = Math.floor(servidorSeg / 60) * 60;
  const primeira = base + 60 - servidorSeg > 30 ? base + 60 : base + 120;
  const opcoes = [0, 1, 2, 3, 4].map(i => primeira + i * 60);
  return opcoes.reduce((m, x) => Math.abs(x - servidorSeg - minutos * 60) < Math.abs(m - servidorSeg - minutos * 60) ? x : m);
}

export function aposAbrir(estado, {id, expiraSeg, saldoAntes, preco}, agora) {
  const p = estado.pendente;
  estado.operacao = {id, direcao: p.direcao, setup: p.setup, valor: p.valor, abertaEm: agora, expiraEm: expiraSeg * 1000, saldoAntes, precoEntrada: preco};
  estado.ultimoCandle = p.candle; estado.pendente = null;
  zerarDia(estado, agora); estado.dia.trades++;
  return {estado, msg: `${p.direcao === 'call' ? 'CALL ⬆' : 'PUT ⬇'} ${p.valor} • ${p.setup} • expira ${new Date(expiraSeg * 1000).toLocaleTimeString('pt-BR')}`};
}
export function aberturaFalhou(estado) { estado.pendente = null; return {estado}; }

/** Resultado = saldo depois - saldo antes (uma operação por vez). */
export function aposFechar(estado, saldoDepois, cfg, agora) {
  const op = estado.operacao, resultado = Math.round((saldoDepois - op.saldoAntes) * 100) / 100;
  zerarDia(estado, agora);
  estado.dia.resultado = Math.round((estado.dia.resultado + resultado) * 100) / 100;
  if (resultado > 0) estado.dia.ganhos++; else if (resultado < 0) estado.dia.perdas++;
  estado.historico = [...(estado.historico || []), {em: agora, direcao: op.direcao, setup: op.setup, valor: op.valor, resultado}].slice(-300);
  estado.operacao = null; estado.ultimaSaidaEm = agora;
  if (estado.dia.resultado <= -cfg.travas.perdaMaximaPorDia) estado.travadoHoje = true;
  const tipo = resultado > 0 ? 'GANHOU' : resultado < 0 ? 'PERDEU' : 'EMPATE';
  return {estado, msg: `${tipo} ${resultado >= 0 ? '+' : ''}${resultado.toFixed(2)} • ${op.direcao.toUpperCase()} ${op.setup} • hoje ${estado.dia.resultado.toFixed(2)}`};
}

/**
 * Time Machine para binárias: cada sinal entra na abertura da vela seguinte e
 * é comparado com o fechamento no tempo de expiração. Resultado em "entradas"
 * de 1 (ganho = payout, perda = -1, empate = 0).
 */
export function estudar(listaVelas, listaSessao, cfg, payout) {
  const tam = TEMPOS[cfg.tempoGrafico], ms = tam * 1000;
  const velas = converterVelas(listaVelas, tam).map(x => ({...x, confirmed: true}));
  const sessao = converterVelas(listaSessao, 300).map(x => ({...x, confirmed: true}));
  const passos = Math.max(1, Math.round(cfg.expiracaoMin * 60 / tam));
  const resultados = [];
  for (const [estrategia, nome] of ESTRATEGIAS) {
    const c = {...cfg, estrategia};
    let ganhos = 0, perdas = 0, empates = 0, saldo = 0, pico = 0, queda = 0, livreAte = 0, call = 0, put = 0;
    for (let i = 60; i + passos <= velas.length; i++) {
      const barra = velas[i];
      if (barra.time < livreAte) continue;
      const agora = barra.time; // decide na abertura da vela i, com as anteriores fechadas
      const ctx = sessao.filter(x => x.end < agora);
      const s = sinal(velas.slice(Math.max(0, i - 300), i), ctx.slice(-300), c, agora);
      if (!s.direcao) continue;
      const entrada = barra.o, saida = velas[i + passos - 1].c;
      const certo = s.direcao === 'call' ? saida > entrada : saida < entrada;
      const r = saida === entrada ? 0 : certo ? payout : -1;
      if (r > 0) ganhos++; else if (r < 0) perdas++; else empates++;
      s.direcao === 'call' ? call++ : put++;
      saldo += r; pico = Math.max(pico, saldo); queda = Math.max(queda, pico - saldo);
      livreAte = velas[i + passos - 1].end + 1 + (cfg.pausaEntreTradesSeg || 0) * 1000;
    }
    const total = ganhos + perdas;
    resultados.push({estrategia, nome, trades: ganhos + perdas + empates, ganhos, perdas, empates, call, put,
      acerto: total ? ganhos / total : null, resultado: saldo, piorQueda: queda, porTrade: total ? saldo / (ganhos + perdas + empates) : null});
  }
  return {resultados, ativo: cfg.ativo, tempoGrafico: cfg.tempoGrafico, expiracaoMin: cfg.expiracaoMin, payout,
    inicio: velas[60]?.time || 0, fim: velas.at(-1)?.end || 0, velas: velas.length,
    empate: 1 / (1 + payout),
    aviso: `Resultado em entradas de 1: cada acerto rende ${(payout * 100).toFixed(0)}% e cada erro perde 100%. Para empatar é preciso acertar ${(100 / (1 + payout)).toFixed(1)}% das vezes. Passado não garante futuro.`};
}
