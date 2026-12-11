import {analyze,newWallet,buy,sell,manage,manageSignalExit,FEE,SLIP} from './engine.mjs';
import {trackDrawdown,performance} from './market.mjs';
export const STUDY_MODES=[['continuation','Continuação'],['range','Lateralidade'],['turn','Reversão'],['structure','Combinado estrutural']];
export function summarize(wallet,price){const p=performance(wallet,price),closed=wallet.trades.filter(t=>t.side==='Venda'),gains=closed.reduce((s,t)=>s+Math.max(0,t.pnl||0),0),losses=closed.reduce((s,t)=>s+Math.max(0,-t.pnl||0),0);return{...p,winRate:closed.length?p.wins/closed.length:null,expectancy:closed.length?p.realized/closed.length:null,profitFactor:losses?gains/losses:null,grossGains:gains,grossLosses:losses}}
export function runBacktest(candles,context,options={},now=Date.now()){
 const cs=candles.filter(c=>c.end<now).sort((a,b)=>a.time-b.time),ms=options.intervalMs||60000;if(cs.length<80)throw Error('São necessárias pelo menos 80 velas fechadas (60 de preparação).');if(cs.some((c,i)=>i&&c.time-cs[i-1].time!==ms))throw Error('Histórico com lacunas; comparação cancelada.');
 const wallet=newWallet(),decisions=[];let signals=0,patterns=0,ambiguous=0;const blocks={};const start=60;
 for(let i=start;i<cs.length;i++){
  const bar=cs[i],past=cs.slice(0,i),report={...analyze(past,bar.time,{...options,sessionCandles:context,sessionIntervalMs:300000}),timeframe:options.timeframe};
  const had=!!wallet.qty;manage(wallet,bar.o,bar.time,{maxHoldMs:options.maxHoldMs||0,closeDay:options.closeDay!==false});if(wallet.qty)manageSignalExit(wallet,bar.o,report,bar.time,ms);const exited=had&&!wallet.qty;
  if(report.setup&&report.setup!=='Nenhum')patterns++;if(report.eligible)signals++;else if(report.setup&&report.setup!=='Nenhum')blocks[report.reason]=(blocks[report.reason]||0)+1;
  if(!wallet.qty&&!exited&&report.eligible){const entered=buy(wallet,bar.o,report,bar.time,{intervalMs:ms,cooldownMs:options.cooldownMs||0});if(!entered)decisions.push({time:bar.time,reason:'Entrada rejeitada na abertura seguinte: preço, custos, pausa ou limite.'})}
  else if(!wallet.qty&&!report.eligible)decisions.push({time:bar.time,reason:report.reason});
  if(wallet.qty){const stopTouched=bar.l<=wallet.stop,targetTouched=bar.h>=wallet.target;if(stopTouched&&targetTouched)ambiguous++;if(stopTouched)sell(wallet,Math.min(bar.o,wallet.stop),'Stop histórico'+(targetTouched?' • stop e alvo na mesma vela; stop assumido primeiro':''),bar.end);else if(targetTouched)sell(wallet,Math.max(bar.o,wallet.target),'Alvo histórico',bar.end);else manage(wallet,bar.c,bar.end,{maxHoldMs:options.maxHoldMs||0,closeDay:options.closeDay!==false})}
  trackDrawdown(wallet,bar.c);
 }
 if(wallet.qty)sell(wallet,cs.at(-1).c,'Encerramento no fim da janela histórica',cs.at(-1).end);trackDrawdown(wallet,cs.at(-1).c);
 return{strategy:options.strategy,stats:summarize(wallet,cs.at(-1).c),trades:wallet.trades,rejections:decisions.slice(-200),rejectionCount:decisions.length,signals,patterns,blocks,ambiguous,bars:cs.length-start,warmup:60,start:cs[start].time,end:cs.at(-1).end,source:options.source||'não informado',timeframe:options.timeframe,assumptions:{entry:'Abertura da vela seguinte ao gatilho confirmado.',intrabar:'Se stop e alvo forem tocados na mesma vela, assume stop primeiro; gaps usam abertura.',costRoundTripPct:(FEE+SLIP)*200,closeDay:options.closeDay!==false,maxHoldMs:options.maxHoldMs||0,cooldownMs:options.cooldownMs||0,drawdown:'Observado nos fechamentos e execuções; não mede todo movimento intrabar.',limits:'Sem fila, profundidade do book, limites mínimos da corretora ou latência real. Saídas por tempo são aproximadas ao fechamento da vela.'}};
}
