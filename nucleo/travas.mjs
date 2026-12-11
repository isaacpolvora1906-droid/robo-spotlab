// Travas e dimensionamento (mesmo código do robô de PC)
export function arredondarPasso(qtd, passo) {
  const casas = Math.max(0, Math.round(-Math.log10(passo)));
  const n = Math.floor(qtd / passo + 1e-9) * passo;
  return Number(n.toFixed(casas));
}

// Quantas moedas comprar respeitando perda máxima por trade e valor máximo por ordem.
export function dimensionar({preco, stop, travas, regras}) {
  const riscoPorUnidade = preco - stop;
  if (!(riscoPorUnidade > 0)) return {ok: false, motivo: 'Stop não está abaixo do preço.'};
  const porRisco = travas.perdaMaximaPorTrade / riscoPorUnidade;
  const porValor = travas.valorMaximoPorOrdem / preco;
  const qtd = arredondarPasso(Math.min(porRisco, porValor), regras.passo);
  if (qtd <= 0 || qtd < regras.qtdMin) return {ok: false, motivo: 'Quantidade abaixo do mínimo da Binance com estas travas.'};
  if (qtd * preco < regras.minimo) return {ok: false, motivo: `Ordem de ${(qtd * preco).toFixed(2)} abaixo do mínimo da Binance (${regras.minimo}).`};
  return {ok: true, qtd, valor: qtd * preco, perdaNoStop: qtd * riscoPorUnidade,
    decidiu: porRisco < porValor ? 'perda máxima por trade' : 'valor máximo por ordem'};
}

// Verifica as travas do dia antes de qualquer nova entrada.
export function podeEntrar(estado, travas, agora = Date.now()) {
  zerarDia(estado, agora);
  if (estado.travadoHoje) return {ok: false, motivo: 'Perda máxima do dia atingida. Volta amanhã (00h UTC).'};
  if (estado.dia.trades >= travas.maximoTradesPorDia) return {ok: false, motivo: 'Máximo de trades do dia atingido.'};
  if (estado.dia.resultado <= -travas.perdaMaximaPorDia) return {ok: false, motivo: 'Perda máxima do dia atingida.'};
  // A pior perda possível do próximo trade não pode estourar o limite do dia.
  if (estado.dia.resultado - travas.perdaMaximaPorTrade < -travas.perdaMaximaPorDia)
    return {ok: false, motivo: 'Mais um stop cheio estouraria a perda máxima do dia.'};
  return {ok: true};
}

export function zerarDia(estado, agora = Date.now()) {
  const d = new Date(agora).toISOString().slice(0, 10);
  if (estado.dia?.data !== d) { estado.dia = {data: d, resultado: 0, trades: 0}; estado.travadoHoje = false; }
}

