# Reviva Hub — etapa 1 (o hub)

App Android (Kotlin) que transforma um celular antigo em servidor. Esta etapa traz só o hub:
serviço em segundo plano, painel no app, painel web na rede local (com PIN), limites de RAM/núcleos,
modo (econômico/equilibrado/máximo), monitor de bateria/temperatura e pausa automática por calor.
Os servidores (arquivos, Minecraft, IA local) entram nas próximas etapas.

Funciona a partir do Android 5.0, sem root.

## Gerar o APK (GitHub Actions)
1. Crie um repositório no GitHub e envie todos os arquivos desta pasta (inclusive `.github`).
2. Abra a aba **Actions**, rode **Build APK** (ou faça um push) e aguarde uns 3 a 5 minutos.
3. Baixe o artefato **reviva-hub-debug**, extraia o `.apk` e instale no celular
   (permita "instalar apps de fontes desconhecidas").

## Gerar o APK (Android Studio)
Abra esta pasta no Android Studio e use **Build > Build APK(s)**.

## Usar
1. Abra o app e toque em **Iniciar hub**. Toque em **Permitir uso contínuo** para o Android não matar o serviço.
2. No navegador de qualquer aparelho na mesma rede Wi-Fi, abra o endereço mostrado no app
   (ex.: `http://192.168.0.23:8080`) e digite o PIN.

## Segurança
O painel usa HTTP puro, só dentro da rede local, com PIN de 6 dígitos e bloqueio de 1 minuto após 5 erros.
Não exponha a porta 8080 na internet.

## Etapa 2: servidor de arquivos
Ao abrir o painel web, a seção **Arquivos** lista, envia, baixa, renomeia e exclui arquivos da pasta `RevivaHub`
do armazenamento do celular (ou da pasta do app, se a permissão de armazenamento for negada).
Aceite a permissão de armazenamento no app e, depois, pare e inicie o hub. O servidor de arquivos pode ser ligado e desligado no painel.
