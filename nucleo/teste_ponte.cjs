const vm=require('vm'),fs=require('fs'),assert=require('assert');const c={};vm.createContext(c);
vm.runInContext(fs.readFileSync('android/app/src/main/assets/nucleo.js','utf8')+"\n'ok'",c);
const ev=code=>vm.runInContext(code,c);
const cfgTxt=JSON.stringify({conta:'testnet',confirmoReal:false,simbolo:'BTCUSDT',tempoGrafico:'5m',estrategia:'structure',travas:{perdaMaximaPorTrade:5,perdaMaximaPorDia:20,valorMaximoPorOrdem:50,maximoTradesPorDia:10},pausaEntreTradesSeg:0,tempoMaximoPosicaoSeg:3600,intervaloChecagemSeg:5});
assert.equal(ev(`JSON.stringify(Nucleo.validarConfig(${cfgTxt}))`),'[]');
let estado=ev('JSON.stringify(Nucleo.estadoNovo())');const regras='{"passo":1.0E-5,"qtdMin":1.0E-5,"minimo":5.0}';
const ms=300000,t0=Date.UTC(2026,11,1);let seed=7;const rnd=()=>(seed=(seed*16807)%2147483647)/2147483647;
const path=[90000];for(let i=1;i<3000;i++)path.push(path[i-1]*(1+(rnd()-0.5)*0.006+Math.sin(i/40)*0.0008));
let compras=0,vendas=0;
for(let k=500;k<2990;k++){const now=t0+k*ms+150000,rows=[];for(let i=k-499;i<=k;i++){const t=t0+i*ms,o=path[i-1],cl=path[i];rows.push([t,String(o),String(Math.max(o,cl)*1.0008),String(Math.min(o,cl)*0.9992),String(cl),"10",t+ms-1,String(10*o),1,"5",0,"0"])}
 const velas=JSON.stringify(rows),preco=path[k];
 const r=JSON.parse(ev(`JSON.stringify(Nucleo.ciclo(${estado},{velas:${velas},velas5m:${velas},preco:${preco},regras:${regras}},${cfgTxt},${now}))`));
 estado=JSON.stringify(r.estado);
 for(const a of r.acoes){const fill=JSON.stringify({symbol:'BTCUSDT',executedQty:a.qtd.toFixed(5),cummulativeQuoteQty:(a.qtd*preco).toFixed(8),fills:[]});
  if(a.tipo==='COMPRAR'){const x=JSON.parse(ev(`JSON.stringify(Nucleo.aposCompra(${estado},${fill},${now}))`));estado=JSON.stringify(x.estado);compras++}
  else{const q=+ev(`Nucleo.qtdVenda(${estado},${1.0E-4},${1.0E-5})`);assert(q>0);const x=JSON.parse(ev(`JSON.stringify(Nucleo.aposVenda(${estado},${fill},${JSON.stringify(a.motivo)},${JSON.stringify(JSON.parse(cfgTxt).travas)},${now}))`));estado=JSON.stringify(x.estado);vendas++;if(vendas===1)console.log('ex.:',x.msg)}}}
const e=JSON.parse(estado);console.log('compras',compras,'vendas',vendas,'trades no histórico',e.historico.length,'tamanho estado',estado.length);
