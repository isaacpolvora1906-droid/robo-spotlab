export function decodeBinance(message,symbol='BTCBRL'){
 const d=message.data||message;if(d.s!==symbol)return null;
 if(d.e==='aggTrade'){const price=+d.p;if(!(price>0)||!Number.isFinite(+d.E))return null;return{kind:'price',price,eventTime:+d.E,tradeTime:Number.isFinite(+d.T)?+d.T:+d.E}}
 if(d.e!=='kline'||!d.k)return null;const k=d.k,c={time:+k.t,end:+k.T,o:+k.o,h:+k.h,l:+k.l,c:+k.c,v:+k.v,q:+k.q,buy:+k.V,eventTime:+d.E,confirmed:k.x===true};if(!Object.entries(c).filter(([key])=>key!=='confirmed').every(([,v])=>Number.isFinite(v))||c.l<=0||c.h<Math.max(c.o,c.c)||c.l>Math.min(c.o,c.c)||c.v<0)return null;return{kind:'kline',interval:k.i,candle:c,price:c.c,eventTime:+d.E};
}
export function mergeMarket(a,b,limit=2200){const out=new Map(a.map(c=>[c.time,c]));for(const c of b){const old=out.get(c.time);if(!old||(!old.confirmed&&c.confirmed)||(old.confirmed!==true&&(c.eventTime||0)>=(old.eventTime||0))||(old.confirmed===true&&c.confirmed===true&&(c.eventTime||0)>=(old.eventTime||0)))out.set(c.time,c)}return [...out.values()].sort((a,b)=>a.time-b.time).slice(-limit)}
export function closedMarket(candles,serverNow){return candles.filter(c=>c.confirmed===true||(c.confirmed!==false&&c.end<serverNow-2000))}
export function decodeBybit(d){if(d.topic!=='tickers.BTCUSDT'||!d.data)return null;const price=+d.data.lastPrice,time=+d.ts;return price>0&&Number.isFinite(time)?{symbol:'BTCUSDT',quote:'USDT',price,eventTime:time}:null}
export class PublicStream{
 constructor({url,onData,onState,onOpen,onError,heartbeat=false}){Object.assign(this,{url,onData,onState,onOpen,onError,heartbeat});this.stopped=false;this.socket=null;this.attempt=0;this.retry=null;this.ping=null;this.state='desconectado'}
 start(){if(this.socket||this.stopped)return;this.state='conectando';this.onState(this.state);try{const ws=new WebSocket(this.url);this.socket=ws;ws.onopen=()=>{if(this.stopped)return;this.state='conectado';this.onState(this.state);this.onOpen?.(ws);if(this.heartbeat)this.ping=setInterval(()=>{if(ws.readyState===1)ws.send(JSON.stringify({op:'ping'}))},20000)};ws.onmessage=e=>{if(this.stopped)return;try{const message=JSON.parse(e.data);this.onData(message);this.attempt=0}catch(error){this.onError?.(error)}};ws.onerror=()=>{this.state='erro de conexão';this.onState(this.state)};ws.onclose=()=>{clearInterval(this.ping);this.socket=null;if(this.stopped)return;this.state='reconectando';this.onState(this.state);this.retry=setTimeout(()=>this.start(),Math.min(30000,1000*2**Math.min(this.attempt++,5)))}}catch{this.socket=null;this.state='indisponível';this.onState(this.state);this.retry=setTimeout(()=>this.start(),5000)}}
 stop(){this.stopped=true;clearTimeout(this.retry);clearInterval(this.ping);if(this.socket){this.socket.onclose=null;this.socket.close();this.socket=null}this.state='desconectado';this.onState(this.state)}
}

export function applyLiveTrade(candles,trade,intervalMs){
 if(trade.kind!=='price'||!Number.isFinite(trade.tradeTime)||!Number.isFinite(trade.price)||trade.price<=0)return candles;
 const time=Math.floor(trade.tradeTime/intervalMs)*intervalMs,old=candles.find(c=>c.time===time);
 if(old&&(old.confirmed===true||trade.eventTime<(old.eventTime||0)||trade.tradeTime<(old.lastTradeTime||0)))return candles;
 const c=old?{...old,h:Math.max(old.h,trade.price),l:Math.min(old.l,trade.price),c:trade.price,confirmed:false,eventTime:trade.eventTime,lastTradeTime:trade.tradeTime}:{time,end:time+intervalMs-1,o:trade.price,h:trade.price,l:trade.price,c:trade.price,v:0,q:0,buy:0,confirmed:false,eventTime:trade.eventTime,lastTradeTime:trade.tradeTime};
 return mergeMarket(candles,[c]);
}
