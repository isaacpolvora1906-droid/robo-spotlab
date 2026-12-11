# Robô Spot Lab: app Android para IQ Option

O app usa as 7 estratégias do Spot Lab Simulador para abrir opções **turbo** (1 a 5 minutos) na IQ Option, **sem pedir confirmação**. O sinal de compra do Spot Lab vira **CALL**. Para o **PUT**, o app lê o gráfico invertido (1/preço): um sinal de compra ali corresponde a um sinal de queda no gráfico normal.

## Travas

- Valor fixo por operação, **sem martingale**.
- Perda máxima por dia: o robô não abre a operação que, se perder, estouraria o limite.
- Valor máximo por operação, máximo de operações por dia e pausa entre operações.
- Payout mínimo: não opera se o payout do ativo estiver abaixo do valor escolhido.
- Filtro de notícias: pausa as entradas perto de notícias de alto impacto das moedas do par (juros, inflação, payroll, falas de bancos centrais).
- Botão PARAR, no app ou na notificação. Uma operação já aberta vai até a expiração.

O robô roda em segundo plano, com uma notificação fixa, e continua com a tela bloqueada. Ele volta sozinho se o Android o fechar ou se o celular reiniciar.

## Instalar

Baixe o APK mais recente em **Releases** deste repositório, abra e permita a instalação de fontes desconhecidas.

## Primeiro uso

1. Em **Ajustes**, entre com o e-mail e a senha da IQ Option. Se ela pedir um código, digite o código que chegar.
2. Deixe a conta em **TREINO**, escolha o ativo (os -OTC funcionam nos fins de semana), as velas, a expiração e o valor.
3. Na aba **Testar**, rode as 7 estratégias e escolha uma que tenha ficado acima do empate.
4. No **Painel**, libere o uso de bateria e toque em **Ligar robô**.

## Importante

- **A IQ Option não tem API oficial.** O app usa o mesmo caminho do site, como as bibliotecas da comunidade (`iqoptionapi`). Se a IQ Option mudar o site, o robô pode parar de funcionar, e ela pode bloquear contas que usam robôs.
- **O app nunca foi testado contra a IQ Option real.** Use a conta de treino até ver as operações aparecendo certas no app da IQ.
- O e-mail e a senha ficam criptografados só no celular, para o robô entrar de novo quando a sessão expirar. Se a IQ Option pedir código nessa hora, o robô para e avisa.
- A IQ Option não tem autorização da CVM para atuar no Brasil.
- Em opções binárias, o payout é menor que 100%: com payout de 85%, é preciso acertar cerca de 54% das vezes só para empatar. A aba Testar mostra isso para cada estratégia.
- Resultado no teste ou na conta de treino não garante lucro na conta real.

## Estrutura

- `nucleo/iq.mjs`: lógica das binárias (sinal CALL/PUT, travas, expiração, Time Machine). Testes: `node nucleo/teste-iq.mjs`.
- `nucleo/noticias.mjs`: filtro de notícias (forex e cripto).
- `nucleo/motor/`: motor do Spot Lab, sem alterações.
- `android/`: app Kotlin (serviço em segundo plano, conexão com a IQ Option e telas em `assets/ui.html`).
- Para regerar o núcleo: `npx esbuild nucleo/nucleo-iq.mjs --bundle --format=iife --global-name=Nucleo --minify --outfile=android/app/src/main/assets/nucleo.js`.
