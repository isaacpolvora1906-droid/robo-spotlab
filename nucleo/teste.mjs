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
