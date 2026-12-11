import {analyzeStructure,STRUCTURAL_MODES} from './structure.mjs';
// User-defined combined execution cost: 0.07% round trip, 0.035% per side.
export const FEE=.00035,SLIP=0;
export const TIMEFRAMES={"1s":1000,"5s":5000,"15s":15000,"30s":30000,"1m":60000,"3m":180000,"5m":300000,"15m":900000,"30m":1800000,"1h":3600000};
const avg=a=>a.reduce((x,y)=>x+y,0)/a.length;
export function ema(a,n){let v=avg(a.slice(0,n));for(const x of a.slice(n))v=x*2/(n+1)+v*(1-2/(n+1));return v}
export function rsi(a,n=14){let g=0,l=0;for(let i=a.length-n;i<a.length;i++){let d=a[i]-a[i-1];g+=Math.max(d,0);l+=Math.max(-d,0)}return g+l===0?50:l===0?100:100-100/(1+g/l)}
export function parseKlines(rows){if(!Array.isArray(rows))throw Error('Candles inválidos');return rows.map(r=>({time:+r[0],o:+r[1],h:+r[2],l:+r[3],c:+r[4],v:+r[5],end:+r[6],q:+r[7],buy:+r[9]})).filter(c=>Object.values(c).every(Number.isFinite)&&c.o>0&&c.l>0&&c.h>=Math.max(c.c,c.o,c.l)&&c.l<=Math.min(c.c,c.o)&&c.v>=0&&c.q>=0&&c.buy>=0&&c.buy<=c.v)}
export function poc(cs){if(!cs.length)return null;const lo=Math.min(...cs.map(c=>c.l)),hi=Math.max(...cs.map(c=>c.h)),step=(hi-lo)/32||1,bins=Array(32).fill(0);for(const c of cs){const i=Math.min(31,Math.floor(((c.h+c.l+c.c)/3-lo)/step));bins[i]+=c.v}return lo+(bins.indexOf(Math.max(...bins))+.5)*step}
export function analyze(candles,now=Date.now(),options={}){
 if(!options.intrabar)return analyzeClosed(candles,now,options);
 const visible=candles.filter(c=>c.time<=now).sort((a,b)=>a.time-b.time);
 const latest=visible.at(-1),forming=latest&&latest.end>=now;
 const input=visible.map(c=>c===latest&&forming?{...c,end:now-1}:c);
 const result=analyzeClosed(input,now,options);
 const wording=t=>typeof t==='string'?t.replaceAll('fechamento','preço durante a formação').replaceAll('Fechamento','Preço durante a formação').replaceAll('fechando','negociando'):t;
 return {...result,intrabar:!!forming,evaluatedAt:now,closedAt:forming?null:result.closedAt,candleEnd:latest?.end,reason:wording(result.reason),trigger:wording(result.trigger),checks:result.checks?.map(([a,b])=>[a,wording(b)])};
}
function analyzeClosed(candles,now=Date.now(),options={}){
 if(STRUCTURAL_MODES.includes(options.strategy))return analyzeStructure(candles,now,{...options,fee:FEE,slip:SLIP});
 const intervalMs=options.intervalMs||300000;
 const cs=candles.filter(c=>c.end<now).sort((a,b)=>a.time-b.time),base={verdict:'Ficar de fora',reason:'Aguardando 60 candles fechados e sessão completa.',setup:'Nenhum',checks:[],ready:false};
 if(cs.length<60)return base;const last=cs.at(-1);if(now-last.end>Math.max(intervalMs*1.2,15000))return {...base,reason:'Candles atrasados; entradas bloqueadas.'};for(let i=1;i<cs.length;i++)if(cs[i].time-cs[i-1].time!==intervalMs)return {...base,reason:'Lacuna no histórico; aguarde dados contínuos.'};
 const utc=new Date(last.time).toISOString().slice(0,10),context=(options.sessionCandles||cs).filter(c=>c.end<=last.end).sort((a,b)=>a.time-b.time),session=context.filter(c=>new Date(c.time).toISOString().startsWith(utc)),contextMs=options.sessionIntervalMs||intervalMs,previousStart=Date.parse(utc)-86400000,prevDay=context.filter(c=>c.time>=previousStart&&c.time<Date.parse(utc)),previousComplete=prevDay.length===86400000/contextMs&&prevDay[0]?.time===previousStart;
 const complete=session.length>0&&session[0].time%86400000===0&&session.every((c,i)=>i===0||c.time-session[i-1].time===contextMs)&&last.end-session.at(-1).end<=contextMs+intervalMs;
 if(!complete||session.reduce((sum,c)=>sum+c.v,0)<=0)return base;const close=cs.map(c=>c.c),p=last.c,e9=ema(close,9),e21=ema(close,21),old21=ema(close.slice(0,-3),21),vw=session.reduce((s,c)=>s+c.q,0)/session.reduce((s,c)=>s+c.v,0),atr=avg(cs.slice(-14).map((c,i)=>Math.max(c.h-c.l,Math.abs(c.h-cs[cs.length-15+i].c),Math.abs(c.l-cs[cs.length-15+i].c)))),rv=last.v/(avg(cs.slice(-21,-1).map(c=>c.v))||1),rs=rsi(close),ag=last.v?last.buy/last.v:0;
 const history=cs.slice(-21,-1),res=Math.max(...history.map(c=>c.h)),sup=Math.min(...history.map(c=>c.l)),recent=cs.slice(-5),before=cs.slice(-10,-5),higher=Math.max(...recent.map(c=>c.h))>Math.max(...before.map(c=>c.h))&&Math.min(...recent.map(c=>c.l))>Math.min(...before.map(c=>c.l)),lower=Math.max(...recent.map(c=>c.h))<Math.max(...before.map(c=>c.h))&&Math.min(...recent.map(c=>c.l))<Math.min(...before.map(c=>c.l));
 const trend=p>vw&&e9>e21&&e21>old21&&higher?'Alta':p<vw&&e9<e21&&e21<old21&&lower?'Baixa':Math.abs(e21-old21)<atr*.25?'Lateral':'Indefinido';
 const pull=trend==='Alta'&&last.l<=Math.max(e21,vw)+atr*.3&&p>e9&&last.c>last.o&&cs.at(-2).v<avg(cs.slice(-12,-2).map(c=>c.v));
 const breakout=trend==='Alta'&&p>res&&cs.at(-2).c<=res&&rv>=1.5;
 const mean=trend==='Lateral'&&cs.at(-2).c<vw-2*atr&&last.c>cs.at(-2).c&&rsi(close.slice(0,-1))<30&&rs>rsi(close.slice(0,-1));
 const previous=cs.at(-2),previousRsi=rsi(close.slice(0,-1)),priorPeak=Math.max(...cs.slice(-21,-1).map(c=>c.h)),dropAtr=(priorPeak-previous.c)/atr,stretched=(Math.max(e21,vw)-previous.c)/atr;
 const fallingWatch=atr>0&&previousRsi<=35&&dropAtr>=2&&stretched>=1.5;
 const recovery=last.c>previous.h&&last.l>=previous.l&&last.c>last.o&&rs>previousRsi;
 const reversal=fallingWatch&&recovery;
 const strategy=options.strategy||'master',allowMaster=strategy!=='reversal',allowReversal=strategy!=='master';
 const setup=allowReversal&&reversal?'Reversão após queda':allowMaster&&breakout?'Rompimento':allowMaster&&pull?'Pullback':allowMaster&&mean?'Reversão à média':'Nenhum';const stop=mean?Math.min(...cs.slice(-5).map(c=>c.l))-atr*.2:breakout?Math.min(last.l,res-atr*.3):Math.min(...cs.slice(-5).map(c=>c.l))-atr*.2;
 const entry=p*(1+SLIP),risk=entry-stop,targets=[res,Math.max(...prevDay.map(c=>c.h)),vw,poc(session),...(setup==='Reversão após queda'?[e21]:[])].filter(x=>Number.isFinite(x)&&x>entry+atr*.2).sort((a,b)=>a-b),target=mean?vw:(targets[0]??null),netRisk=entry*(1+FEE)-stop*(1-SLIP)*(1-FEE),reward=target?target*(1-SLIP)*(1-FEE)-entry*(1+FEE):0,rr=netRisk>0?reward/netRisk:0;
 const exhaustion=rsi(close.slice(0,-1))>=70&&last.c<previous.l;
 const checks=[['Momentum / sessão',`RVOL ${rv.toFixed(2)}×; variação desde 00h UTC ${((p/session[0].o-1)*100).toFixed(2)}%. Sem abertura de bolsa.`],['VWAP / perfil',`VWAP ${vw.toFixed(2)}; POC aproximada ${poc(session).toFixed(2)}; anterior ${previousComplete?poc(prevDay).toFixed(2):'indisponível'}. Perfil estimado por candle, não por negócio.`],['Price Action',`Estrutura ${trend.toLowerCase()}; suporte ${sup.toFixed(2)}, resistência ${res.toFixed(2)}.`],['Pullback',pull?'Gatilho confirmado.':'Sem gatilho de pullback.'],['Breakout',breakout?'Gatilho confirmado com RVOL ≥ 1,5.':'Sem rompimento confirmado.'],['Reversões',`Após queda: ${reversal?'recuperação confirmada':fallingWatch?'queda detectada; falta recuperação':'sem condição de queda esticada'}. Queda ${dropAtr.toFixed(1)} ATR; distância ${stretched.toFixed(1)} ATR; RSI anterior ${previousRsi.toFixed(1)} → ${rs.toFixed(1)}. Reversão lateral: ${mean?'confirmada':'ausente'}.`],['Fluxo',`Agressão compradora agregada ${(ag*100).toFixed(1)}%. Proxy de candle; sem identificação institucional, book ou absorção.`],['Duração / scalp',`ATR ${(atr/p*100).toFixed(2)}%; alvo técnico e R/R líquido ${rr.toFixed(2)}. Sem scalp forçado.`]];
 let reason=setup==='Nenhum'?(allowReversal&&fallingWatch&&!recovery?'Queda esticada identificada; aguardando fechamento acima da máxima anterior, fundo preservado e RSI crescente.':strategy==='reversal'?'Modo reversão: ainda não há queda esticada com recuperação confirmada.':trend==='Baixa'?'Estrutura de baixa: Spot aguarda um cenário de compra; não abre venda descoberta.':trend==='Indefinido'?'Tendência indefinida: nenhum cenário de entrada confirmado.':trend==='Alta'?`Alta sem pullback ou rompimento confirmado; RVOL ${rv.toFixed(2)}×.`:`Lateral sem reversão confirmada; RSI ${rs.toFixed(1)}.`):ag<.55?'Agressão compradora agregada inferior a 55%.':risk<=0||risk<atr*.5?'Stop técnico muito curto ou inválido.':risk/p>.03?'Stop exige mais de 3% de distância.':!target?'Nenhum alvo técnico acima da entrada.':rr<1.5?'Relação retorno/risco líquido inferior a 1,5.':options.strict?'Filtro estrito: tape institucional indisponível.':options.news?'Pausa manual para notícia/catalisador.':'Confluência quantitativa confirmada; elegível para compra simulada.';
 const eligible=setup!=='Nenhum'&&ag>=.55&&risk>=atr*.5&&risk/p<=.03&&target&&rr>=1.5&&!options.strict&&!options.news;
 return {ready:true,verdict:eligible?'Comprar':'Ficar de fora',eligible:!!eligible,reason,setup,strategy,fallingWatch,recovery,dropAtr,stretched,exhaustion,trend,entry,stop,target,rr,atr,vw,rs,rv,ag,res,sup,poc:poc(session),previousPoc:previousComplete?poc(prevDay):null,candle:last.time,closedAt:last.end,checks,trigger:setup==='Reversão após queda'?`RSI anterior ≤ 35, queda ≥ 2 ATR, distância ≥ 1,5 ATR; fechamento acima de ${previous.h.toFixed(2)} e fundo preservado`:setup==='Rompimento'?`Fechamento acima de ${res.toFixed(2)} com RVOL ≥ 1,5`:setup==='Pullback'?'Reteste de VWAP/EMA21 e fechamento acima da EMA9 com candle comprador':setup==='Reversão à média'?'Recuperação após distância > 2 ATR da VWAP, RSI anterior < 30 e crescente':allowReversal&&fallingWatch?`Aguardar fechamento acima de ${previous.h.toFixed(2)}, mínima ≥ ${previous.l.toFixed(2)} e RSI crescente`:strategy==='reversal'?'Aguardar queda esticada e recuperação confirmada':'Aguardar pullback, rompimento ou reversão confirmada'};
}
export function newWallet(){return{cash:1000,qty:0,entry:0,stop:0,target:0,trades:[],day:'',baseline:1000,locked:false,lastCandle:0}}
export function entryDecision(s,price,report,now,options={}){
 if(s.qty)return {allowed:false,reason:'Já existe uma posição aberta.'};
 if(s.locked)return {allowed:false,reason:'Limite diário de perda atingido.'};
 if(!report.eligible)return {allowed:false,reason:report.reason||'Sem gatilho compatível neste candle.'};
 if(s.lastCandle===report.candle||options.blockCandle===report.candle)return {allowed:false,reason:'Este candle já foi operado; aguardando o próximo.'};
 if((s.lastExitAt||0)+(options.cooldownMs||0)>now)return {allowed:false,reason:'Pausa entre operações em andamento.'};
 if(report.intrabar&&(!Number.isFinite(report.evaluatedAt)||now-report.evaluatedAt>2000))return {allowed:false,reason:'Análise intrabar desatualizada.'};
 if(Number.isFinite(report.closedAt)&&now-report.closedAt>Math.max(2000,Math.min(options.intervalMs||300000,30000)))return {allowed:false,reason:'Gatilho antigo: aguardando um novo candle fechado.'};
 const p=price*(1+SLIP);if(!Number.isFinite(p)||!(report.stop<p&&report.target>p))return {allowed:false,reason:'Preço atual fora da faixa entre stop e alvo.'};
 const riskUnit=p*(1+FEE)-report.stop*(1-SLIP)*(1-FEE),netReward=report.target*(1-SLIP)*(1-FEE)-p*(1+FEE),rr=netReward/riskUnit;
 if(riskUnit<=0||rr<1.5)return {allowed:false,reason:'Preço mudou: retorno/risco líquido atual menor que 1,5.',rr};
 const qty=Math.min(50/(p*(1+FEE)),s.cash/(p*(1+FEE)),5/riskUnit);
 if(!(qty>0))return {allowed:false,reason:'Saldo fictício insuficiente.'};
 return {allowed:true,reason:'Confluência e custos validados ao preço atual.',price:p,qty,rr};
}
export function buy(s,price,report,now,options={}){const d=entryDecision(s,price,report,now,options);if(!d.allowed)return false;const p=d.price,qty=d.qty;s.cash-=qty*p*(1+FEE);s.qty=qty;s.entry=p;s.stop=report.stop;s.target=report.target;s.lastCandle=report.candle;s.entryAt=now;s.trades.push({time:now,side:'Compra',price:p,qty,fee:qty*p*FEE,reason:report.setup+(report.intrabar?' • intrabar':''),timeframe:report.timeframe||'5m',stop:s.stop,target:s.target,rr:d.rr,family:report.family||report.setup,analysis:{modelVersion:report.modelVersion||'legacy',intrabar:!!report.intrabar,evaluatedAt:report.evaluatedAt,candleEnd:report.candleEnd,signalTime:report.candle,context:report.context||{trend:report.trend},trigger:report.trigger,stop:report.stop,target:report.target,invalidation:`Preço atingir stop ${report.stop}`,reason:report.reason,closedAt:report.closedAt}});return true}
export function sell(s,price,reason,now){if(!s.qty)return false;const p=price*(1-SLIP),qty=s.qty;s.cash+=qty*p*(1-FEE);s.trades.push({time:now,side:'Venda',price:p,qty,fee:qty*p*FEE,reason,family:s.trades.findLast(t=>t.side==='Compra')?.family||'Legado',entryTime:s.entryAt,timeframe:s.trades.findLast(t=>t.side==='Compra')?.timeframe||'5m',heldMs:s.entryAt?now-s.entryAt:0,pnl:qty*(p*(1-FEE)-s.entry)-(s.trades.findLast(t=>t.side==='Compra')?.fee??qty*s.entry*FEE)});s.qty=0;s.entry=0;s.stop=0;s.target=0;s.entryAt=0;s.lastExitAt=now;return true}
export function manage(s,price,now,options={}){const d=new Date(now).toISOString().slice(0,10),eq=s.cash+s.qty*price;if(s.day!==d){s.day=d;s.baseline=eq;s.locked=false}if(eq<=s.baseline-20){s.locked=true;sell(s,price,'Limite diário de perda',now);return}if(s.qty&&price<=s.stop)sell(s,price,'Stop técnico',now);else if(s.qty&&price>=s.target)sell(s,price,'Alvo técnico',now);else applyTimeExit(s,price,now,options)}

export function aggregateCandles(candles,intervalMs,now=Date.now()){
 const groups=new Map();for(const c of candles){const t=Math.floor(c.time/intervalMs)*intervalMs;let g=groups.get(t);if(!g){g=[];groups.set(t,g)}g.push(c)}const out=[];
 for(const [t,group] of groups){group.sort((a,b)=>a.time-b.time);if(t+intervalMs>now||group.length!==intervalMs/1000||group[0].time!==t||group.some((c,i)=>c.time!==t+i*1000))continue;out.push({time:t,end:t+intervalMs-1,o:group[0].o,c:group.at(-1).c,h:Math.max(...group.map(c=>c.h)),l:Math.min(...group.map(c=>c.l)),v:group.reduce((s,c)=>s+c.v,0),q:group.reduce((s,c)=>s+c.q,0),buy:group.reduce((s,c)=>s+c.buy,0)})}return out;
}
export function applyTimeExit(s,price,now,options={}){if(!s.qty)return false;const entryAt=s.entryAt||s.trades.findLast(t=>t.side==='Compra')?.time;if(!Number.isFinite(entryAt))return false;if(options.closeDay&&new Date(entryAt).toISOString().slice(0,10)!==new Date(now).toISOString().slice(0,10))return sell(s,price,'Encerramento da sessão UTC',now);if(options.maxHoldMs>0&&now-entryAt>=options.maxHoldMs)return sell(s,price,'Tempo máximo da operação',now);return false}

export function manageSignalExit(s,price,report,now,intervalMs=300000){
 const signalAt=report.intrabar?report.evaluatedAt:report.closedAt;
 if(!s.qty||!report.ready||!Number.isFinite(signalAt)||now-signalAt>(report.intrabar?2000:Math.min(intervalMs,30000)))return false;
 const lastBuy=s.trades.findLast(t=>t.side==='Compra'),isRecovery=lastBuy?.reason?.startsWith('Reversão após queda')||lastBuy?.family==='reversal';
 const entryCost=lastBuy&&lastBuy.qty>0?lastBuy.fee/lastBuy.qty:s.entry*FEE;const profitable=price*(1-SLIP)*(1-FEE)>s.entry+entryCost;
 if(report.exhaustion&&profitable)return sell(s,price,'Exaustão após alta com resultado líquido positivo',now);
 if(report.trend==='Baixa'&&!isRecovery)return sell(s,price,'Estrutura de baixa confirmada',now);
 return false;
}
