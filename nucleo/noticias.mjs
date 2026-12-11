// Filtro de notícias: lê feeds RSS de cripto, marca manchetes com risco forte
// e decide se o robô deve evitar novas entradas (ou sair). Classificação por
// palavras-chave: simples e transparente, não entende ironia nem contexto.

const NEGATIVAS = [
  // inglês
  ['hack', 3], ['hacked', 3], ['exploit', 3], ['drained', 3], ['stolen', 3], ['breach', 2],
  ['bankrupt', 3], ['insolven', 3], ['collapse', 3], ['halts withdrawals', 3], ['withdrawals paused', 3],
  ['suspends withdrawals', 3], ['delist', 2], ['ban ', 2], ['bans ', 2], ['banned', 2], ['crackdown', 2],
  ['sues', 2], ['lawsuit', 2], ['charged', 2], ['fraud', 2], ['investigation', 1],
  ['crash', 2], ['plunge', 2], ['plummet', 2], ['liquidation', 1], ['sell-off', 1], ['selloff', 1],
  ['outage', 2], ['depeg', 3], ['emergency', 2], ['rate hike', 1], ['war ', 1],
  // português
  ['hackeado', 3], ['ataque hacker', 3], ['invasão', 3], ['roubo', 3], ['falência', 3], ['colapso', 3],
  ['suspende saques', 3], ['saques suspensos', 3], ['proíbe', 2], ['proibição', 2], ['processa', 2],
  ['fraude', 2], ['investigação', 1], ['despenca', 2], ['desaba', 2], ['derrete', 2], ['tombo', 1],
  ['liquidações', 1], ['pane', 2], ['emergência', 2], ['guerra ', 1],
];
const POSITIVAS = [
  ['etf approv', 2], ['approves etf', 2], ['inflow', 1], ['record high', 1], ['all-time high', 1],
  ['adoption', 1], ['rally', 1], ['surge', 1], ['aprova etf', 2], ['máxima histórica', 1],
  ['recorde', 1], ['dispara', 1], ['adoção', 1], ['entrada de capital', 1],
];
const ATIVOS = {
  BTC: ['bitcoin', 'btc'], ETH: ['ethereum', 'ether', 'eth'], SOL: ['solana', 'sol'], BNB: ['bnb', 'binance coin'],
  XRP: ['xrp', 'ripple'], ADA: ['cardano', 'ada'], DOGE: ['dogecoin', 'doge'],
};
// palavras que indicam o mercado todo (afetam qualquer moeda)
const MERCADO = ['crypto', 'cripto', 'binance', 'stablecoin', 'tether', 'usdt ', 'sec ', 'fed ', 'exchange', 'corretora'];

// Termo terminado em espaço = palavra exata; senão vale como começo de palavra (hack → hacked, hackers).
const L = 'a-z0-9à-öø-ÿ';
const esc = w => w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
function tem(texto, termo) {
  const exata = termo.endsWith(' '), w = esc(termo.trim());
  return new RegExp(`(^|[^${L}])${w}${exata ? `($|[^${L}])` : ''}`).test(texto);
}

const limpar = s => String(s || '')
  .replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1').replace(/<[^>]+>/g, ' ')
  .replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#39;|&apos;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>')
  .replace(/&#(\d+);/g, (_, n) => String.fromCharCode(+n)).replace(/\s+/g, ' ').trim();
const tag = (bloco, nome) => { const m = bloco.match(new RegExp(`<${nome}[^>]*>([\\s\\S]*?)</${nome}>`, 'i')); return m ? limpar(m[1]) : ''; };

/** Extrai manchetes de um XML RSS ou Atom. */
export function lerFeed(xml, fonte) {
  const out = [];
  const blocos = String(xml || '').match(/<item[\s>][\s\S]*?<\/item>|<entry[\s>][\s\S]*?<\/entry>/gi) || [];
  for (const b of blocos) {
    const titulo = tag(b, 'title');
    let link = tag(b, 'link'); if (!link) { const m = b.match(/<link[^>]*href="([^"]+)"/i); link = m ? m[1] : ''; }
    const data = Date.parse(tag(b, 'pubDate') || tag(b, 'published') || tag(b, 'updated') || tag(b, 'dc:date'));
    if (titulo && Number.isFinite(data)) out.push({titulo, link, em: data, fonte});
  }
  return out;
}

// Forex: eventos de alto impacto que costumam dar movimentos bruscos.
const IMPACTO = ['interest rate', 'rate decision', 'rate cut', 'rate hike', 'raises rates', 'cuts rates', 'holds rates',
  'nonfarm', 'non-farm', 'payrolls', 'nfp ', 'cpi ', 'inflation data', 'inflation report', 'gdp ', 'fomc', 'powell',
  'lagarde', 'bailey', 'ueda', 'press conference', 'intervention', 'emergency', 'flash crash', 'juros', 'copom',
  'payroll', 'inflação', 'pib ', 'intervenção', 'decisão de juros'];
const MOEDAS = {
  USD: ['usd', 'dollar', 'dólar', 'fed ', 'fomc', 'powell', 'us ', 'u.s.', 'treasury', 'nonfarm', 'payrolls', 'eua'],
  EUR: ['eur', 'euro', 'ecb', 'bce', 'lagarde', 'eurozone', 'zona do euro'],
  GBP: ['gbp', 'pound', 'sterling', 'boe ', 'bank of england', 'bailey', 'libra'],
  JPY: ['jpy', 'yen', 'iene', 'boj ', 'bank of japan', 'ueda'],
  AUD: ['aud', 'aussie', 'rba ', 'reserve bank of australia'],
  CAD: ['cad', 'loonie', 'boc ', 'bank of canada'],
  CHF: ['chf', 'franc', 'snb ', 'swiss national bank'],
  NZD: ['nzd', 'kiwi', 'rbnz'],
};
export const ehForex = ativo => /^[A-Z]{6}(-OTC)?$/.test(ativo) && !!MOEDAS[ativo.slice(0, 3)] && !!MOEDAS[ativo.slice(3, 6)];

export function classificarForex(titulo, ativo) {
  const t = ' ' + titulo.toLowerCase() + ' ';
  const par = [ativo.slice(0, 3), ativo.slice(3, 6)];
  const relevante = par.some(m => MOEDAS[m].some(w => tem(t, w)));
  const palavras = IMPACTO.filter(w => tem(t, w)).map(w => w.trim());
  const tipo = !relevante ? 'outra' : palavras.length ? 'alto impacto' : 'neutra';
  return {nota: palavras.length ? -3 : 0, tipo, relevante, sobreAtivo: relevante, palavras};
}

/** Pontua uma manchete para a moeda base (ex.: BTC). */
export function classificar(titulo, base) {
  const t = ' ' + titulo.toLowerCase() + ' ';
  const termos = ATIVOS[base] || [base.toLowerCase()];
  const sobreAtivo = termos.some(w => tem(t, w + ' '));
  const sobreMercado = MERCADO.some(w => tem(t, w));
  let neg = 0, pos = 0; const motivos = [];
  for (const [w, p] of NEGATIVAS) if (tem(t, w)) { neg += p; motivos.push(w.trim()); }
  for (const [w, p] of POSITIVAS) if (tem(t, w)) { pos += p; motivos.push(w.trim()); }
  const relevante = sobreAtivo || sobreMercado;
  const nota = relevante ? pos - neg : 0;
  const tipo = !relevante ? 'outra' : nota <= -3 ? 'muito negativa' : nota < 0 ? 'negativa' : nota > 0 ? 'positiva' : 'neutra';
  return {nota, tipo, relevante, sobreAtivo, palavras: [...new Set(motivos)]};
}

/**
 * Junta os feeds, classifica e decide.
 * feeds = [{fonte, xml}], medo = {valor, rotulo} ou null
 * cfg.noticias = {modo: 'desligado'|'bloquear'|'sair', janelaMin}
 */
export function avaliarNoticias(feeds, base, cfg, agora, medo = null) {
  const modo = cfg.noticias?.modo || 'bloquear', janela = (cfg.noticias?.janelaMin || 60) * 60000;
  const vistos = new Set(), itens = [];
  for (const f of feeds || []) for (const n of lerFeed(f.xml, f.fonte)) {
    const chave = n.titulo.toLowerCase().slice(0, 80);
    if (vistos.has(chave) || n.em > agora + 600000) continue; vistos.add(chave);
    itens.push({...n, ...(ehForex(base) ? classificarForex(n.titulo, base) : classificar(n.titulo, base))});
  }
  itens.sort((a, b) => b.em - a.em);
  const recentes = itens.filter(n => agora - n.em <= janela);
  const alerta = recentes.find(n => n.tipo === 'muito negativa' || n.tipo === 'alto impacto');
  const bloquear = modo !== 'desligado' && !!alerta;
  return {
    modo, bloquear, sair: bloquear && modo === 'sair',
    motivo: alerta ? `${alerta.tipo === 'alto impacto' ? 'Notícia de alto impacto' : 'Notícia negativa'} há ${Math.max(1, Math.round((agora - alerta.em) / 60000))} min: ${alerta.titulo}` : 'Nenhuma notícia forte na última ' + (janela / 3600000 >= 1 ? `${janela / 3600000} h` : `${janela / 60000} min`),
    alertaEm: alerta?.em || 0, alertaTitulo: alerta?.titulo || '',
    medo, atualizadoEm: agora,
    itens: itens.filter(n => n.relevante).slice(0, 40).map(({titulo, link, em, fonte, tipo, nota, palavras}) => ({titulo, link, em, fonte, tipo, nota, palavras})),
  };
}

export const FEEDS_FOREX = [
  {fonte: 'FXStreet', url: 'https://www.fxstreet.com/rss/news'},
  {fonte: 'ForexLive', url: 'https://www.forexlive.com/feed/news'},
  {fonte: 'Investing.com', url: 'https://www.investing.com/rss/news_1.rss'},
];
export const feedsPara = ativo => ehForex(ativo) ? FEEDS_FOREX : FEEDS;
export const FEEDS = [
  {fonte: 'Cointelegraph Brasil', url: 'https://br.cointelegraph.com/rss'},
  {fonte: 'Cointelegraph', url: 'https://cointelegraph.com/rss'},
  {fonte: 'CoinDesk', url: 'https://www.coindesk.com/arc/outboundfeeds/rss/'},
  {fonte: 'Decrypt', url: 'https://decrypt.co/feed'},
];
