import assert from 'node:assert';
import * as N from './nucleo-iq.mjs';
const cfg={conta:'treino',confirmoReal:false,ativo:'EURUSD-OTC',ativoId:76,tempoGrafico:'1m',expiracaoMin:3,valorOperacao:2,payoutMinimo:0.7,estrategia:'structure',travas:{perdaMaximaPorDia:10,valorMaximoPorOrdem:5,maximoTradesPorDia:20},pausaEntreTradesSeg:0,noticias:{modo:'bloquear',janelaMin:30}};
assert.deepEqual(N.validarConfig(cfg),[]);assert(N.validarConfig({...cfg,valorOperacao:6}).length);assert(N.validarConfig({...cfg,conta:'real'}).length);
// expiração turbo
assert.equal(N.expiracaoTurbo(1000*60+10,1),1000*60+60);assert.equal(N.expiracaoTurbo(1000*60+40,1),1000*60+120);assert.equal(N.expiracaoTurbo(1000*60+10,3),1000*60+180);
// velas sintéticas estilo IQ
let seed=11;const rnd=()=>(seed=(seed*16807)%2147483647)/2147483647;const t0=Date.UTC(2026,11,10)/1000;
const px=[1.08];for(let i=1;i<1500;i++)px.push(px[i-1]*(1+(rnd()-0.5)*0.0012+Math.sin(i/30)*0.00015));
const iq=(tam,n,ate)=>{const out=[];for(let k=n-1;k>=0;k--){const i=Math.floor(ate/tam)-k;const a=px[(i-1+1500*100)%1500],b=px[(i+1500*100)%1500];out.push({from:i*tam,to:(i+1)*tam,open:a,close:b,min:Math.min(a,b)*0.9998,max:Math.max(a,b)*1.0002,volume:100})}return out};
const v=N.converterVelas(iq(60,10,t0),60);assert.equal(v.length,10);const inv=N.inverter(v);assert(Math.abs(inv[0].o*v[0].o-1)<1e-12&&inv[0].h===1/v[0].l);
// ciclo ao vivo: até achar sinal, abrir, fechar com ganho e perda
let e=N.estadoNovo(),ops=0;
for(let k=0;k<900&&ops<6;k++){const agoraS=t0+k*60+20,agora=agoraS*1000;
 if(e.operacao){if(agora>=e.operacao.expiraEm+5000){const r=N.aposFechar(e,e.operacao.saldoAntes-e.operacao.valor+(ops%2?e.operacao.valor*1.85:0),cfg,agora);e=r.estado;if(ops<=2)console.log(r.msg)}continue}
 const r=N.ciclo(e,{velas:iq(60,300,agoraS),sessao:iq(300,300,agoraS),payout:0.85,aberto:true},cfg,agora);e=r.estado;
 for(const a of r.acoes){assert(a.valor===2&&a.expiracaoMin===3);ops++;e=N.aposAbrir(e,{id:ops,expiraSeg:N.expiracaoTurbo(agoraS,3),saldoAntes:100,preco:1},agora).estado}}
console.log('operações',ops,'dia',JSON.stringify(e.dia));assert(ops>0);
// payout baixo e notícia bloqueiam
let e2=N.estadoNovo();assert(N.ciclo(e2,{velas:iq(60,300,t0),sessao:iq(300,300,t0),payout:0.5,aberto:true},cfg,t0*1000).estado.ultimoMotivo.startsWith('Payout'));
// trava diária
let e3=N.estadoNovo();N.zerarDia(e3,t0*1000);e3.dia.resultado=-9;assert(!N.podeOperar(e3,cfg,t0*1000).ok);
// notícias forex
const agora=t0*1000,rss=`<rss><item><title>Fed holds rates, Powell press conference ahead</title><pubDate>${new Date(agora-10*60000).toUTCString()}</pubDate></item><item><title>Bitcoin hacked</title><pubDate>${new Date(agora-5*60000).toUTCString()}</pubDate></item></rss>`;
const nv=N.avaliarNoticias([{fonte:'T',xml:rss}],'EURUSD-OTC',cfg,agora);assert(nv.bloquear);console.log('notícias:',nv.motivo);
assert(N.feedsPara('EURUSD').length===3&&N.ehForex('EURUSD-OTC'));
// time machine
const a=Date.now();const est=N.estudar(iq(60,700,t0),iq(300,400,t0),cfg,0.85);console.log('estudo',Date.now()-a,'ms',est.resultados.map(r=>`${r.nome}:${r.trades}t ${r.acerto==null?'-':(r.acerto*100).toFixed(0)+'%'} ${r.resultado.toFixed(2)}`).join(' | '));
console.log('OK');
