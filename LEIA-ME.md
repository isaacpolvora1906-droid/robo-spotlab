# Robô Spot Lab: app Android

O app roda o robô inteiro no celular. Ele usa as estratégias do Spot Lab Simulador (sem alterações), envia ordens a mercado na Binance **sem pedir confirmação** e respeita estas travas:

- perda máxima por trade, que também define o tamanho da ordem;
- perda máxima por dia, que trava as entradas até 00h UTC;
- valor máximo por ordem e máximo de trades por dia;
- botão de parada, no app ou na notificação, que vende a posição e desliga o robô.

O robô roda como serviço em primeiro plano, com uma notificação fixa, e continua com a tela apagada. Se o Android o fechar, ele volta sozinho.

## Como gerar o APK (sem instalar nada no PC)

1. Crie um repositório **privado** no GitHub e envie todo o conteúdo desta pasta, inclusive a pasta oculta `.github`.
2. Abra a aba **Actions**. A tarefa "Gerar APK" roda sozinha e leva uns 5 minutos.
3. Abra a execução concluída, baixe **RoboSpotLab-apk** em *Artifacts* e descompacte. Dentro está o `app-debug.apk`.
4. Passe o APK para o celular e instale. O Android vai pedir para permitir a instalação de fontes desconhecidas.

Se preferir, abra a pasta `android/` no Android Studio e use *Build > Build APK*.

## Primeiro uso

1. Em **Ajustes**, toque em "Criar chaves da testnet". Entre com o GitHub e gere uma chave HMAC.
2. Cole a API Key e a Secret Key e salve. Elas ficam criptografadas no celular.
3. Ajuste as travas e a estratégia e toque em **Salvar ajustes**.
4. No **Painel**, toque em **Liberar uso de bateria** e depois em **Ligar robô**.

Requisitos: Android 8 ou mais novo, com o "Android System WebView" atualizado pela Play Store, porque é ele que roda o motor de análise.

## Conta real

Só depois de semanas de resultado na testnet. Em Ajustes, escolha "REAL", marque a confirmação e cadastre a chave da conta real. Crie essa chave **só com permissão de Spot**, sem saque. A Binance pede restrição de IP para liberar negociação, e no celular o IP muda com frequência; se a chave sem restrição de IP não puder negociar, esse é o motivo.

## Limites (leia antes de ligar)

- O stop é vigiado pelo app a cada poucos segundos e **não fica registrado na Binance**. Sem internet, com a bateria acabando ou com o celular desligado, a posição fica sem proteção.
- Alguns fabricantes (Xiaomi, Samsung, Motorola) fecham apps mesmo em primeiro plano. Libere o "início automático" e a bateria sem restrição nas configurações do aparelho.
- A testnet tem preços e liquidez diferentes do mercado real, e o par BTCBRL pode não existir nela. O padrão é BTCUSDT.
- O resultado mostrado não desconta taxas pagas em BNB.
- Resultado na testnet não garante lucro no mercado real.

## Estrutura

- `nucleo/`: lógica do robô em JavaScript (motor do Spot Lab + travas) e os testes (`node nucleo/teste.mjs`).
- `android/app/src/main/assets/nucleo.js`: o núcleo empacotado que o app executa. Para regerar: `npx esbuild nucleo/nucleo.mjs --bundle --format=iife --global-name=Nucleo --minify --outfile=android/app/src/main/assets/nucleo.js`.
- `android/`: app Kotlin (serviço, cliente da Binance e tela em `assets/ui.html`).
