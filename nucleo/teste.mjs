import assert from 'node:assert';
import * as N from './nucleo.mjs';
const cfg={conta:'testnet',simbolo:'BTCUSDT',tempoGrafico:'5m',estrategia:'master',travas:{perdaMaximaPorTrade:5,perdaMaximaPorDia:20,valorMaximoPorOrdem:50,maximoTradesPorDia:10},pausaEntreTradesSeg:0,tempoMaximoPosicaoSeg:3600};
assert.deepEqual(N.validarConfig(cfg),[]);assert(N.validarConfig({...cfg,conta:'real'}).length===1);
const regras={passo:0.00001,qtdMin:0.00001,minimo:5},ms=300000;
const mk=(now,f)=>Array.from({length:400},(_,i)=>{const t=Math.floor(now/ms)*ms-(399-i)*ms,o=f(i),c=f(i+0.9);return[t,o,Math.max(o,c)*1.0005,Math.min(o,c)*0.9995,c,10,t+ms-1,10*o,1,6]});
let e=N.estadoNovo(),compras=0,vendas=0,t0=Date.UTC(2026,11,1);
// varre muitos cenários sintéticos até o motor sinalizar
for(let k=0;k<600&&compras<3;k++){const now=t0+k*ms+1000,f=i=>90000*(1+0.03*Math.sin((i+k)/(7+k%13))+0.0004*(i+k)*(k%3-1)),v=mk(now,f);
 const r=N.ciclo(e,{velas:v,velas5m:v,preco:v.at(-1)[4],regras},cfg,now);e=r.estado;
 for(const a of r.acoes){if(a.tipo==='COMPRAR'){assert(a.qtd*v.at(-1)[4]<=50.01&&a.perdaNoStop<=5.0001);e=N.aposCompra(e,{executedQty:String(a.qtd),cummulativeQuoteQty:String(a.qtd*v.at(-1)[4])},now).estado;compras++}
  else{e=N.aposVenda(e,{executedQty:String(a.qtd),cummulativeQuoteQty:String(a.qtd*v.at(-1)[4])},a.motivo,cfg.travas,now).estado;vendas++}}}
console.log('compras',compras,'vendas',vendas,'dia',e.dia,'motivo:',e.ultimoMotivo);
assert(JSON.stringify(e).length>0);console.log('OK');
// notícias e estudo
const agora=Date.UTC(2026,11,11,12);const rss=`<rss><channel><item><title><![CDATA[Bitcoin plunges after exchange hacked]]></title><link>https://x/1</link><pubDate>${new Date(agora-20*60000).toUTCString()}</pubDate></item><item><title>Bitcoin hits record high</title><link>https://x/2</link><pubDate>${new Date(agora-5*60000).toUTCString()}</pubDate></item><item><title>Old: Bitcoin crash and hack</title><pubDate>${new Date(agora-5*3600000).toUTCString()}</pubDate></item></channel></rss>`;
const nv=N.avaliarNoticias([{fonte:'T',xml:rss}],'BTC',{noticias:{modo:'bloquear',janelaMin:60}},agora);
assert(nv.bloquear&&!nv.sair&&nv.itens.length===3);console.log('notícias:',nv.motivo);
assert(!N.avaliarNoticias([{fonte:'T',xml:rss}],'BTC',{noticias:{modo:'desligado'}},agora).bloquear);
let e2=N.estadoNovo();const rr=N.ciclo(e2,{velas:mk(agora,i=>90000),velas5m:mk(agora,i=>90000),preco:90000,regras,noticias:nv},cfg,agora);assert(rr.estado.ultimoMotivo.startsWith('Entradas pausadas'));
const est=N.estudar(mk(agora,i=>90000*(1+0.02*Math.sin(i/9))),mk(agora,i=>90000*(1+0.02*Math.sin(i/9))),cfg,agora);
console.log(est.resultados.map(r=>r.nome+': '+(r.erro||r.trades+' trades, '+(r.resultado??0).toFixed(2))).join(' | '));
