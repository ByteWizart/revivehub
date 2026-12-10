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

## Etapa 3: servidor de Minecraft
No painel web, a seção **Minecraft** instala o Paper (Java Edition) e o Java para Android, inicia/para/reinicia o servidor,
mostra o console, edita as configurações, faz backup do mundo (salvo em `RevivaHub/backups`) e pode liberar jogadores Bedrock com Geyser + Floodgate.
Os limites de memória, núcleos e o modo do hub valem para o servidor. O hub pausa o Minecraft se o aparelho passar do limite de temperatura.
- O Java vem de builds da comunidade (projeto openjdk-android-hostcraft), fixados por versão e conferidos por SHA-256.
- O Java para Android precisa da `libc++_shared.so` do NDK. O workflow do GitHub copia ela sozinho.
  No Android Studio, copie-a de `<SDK>/ndk/<versão>/toolchains/llvm/prebuilt/*/sysroot/usr/lib/<triple>/` para `app/src/main/jniLibs/<abi>/`.
- Portas: Java 25565 (TCP), Bedrock 19132 (UDP), na rede local.
- Você precisa aceitar o EULA da Mojang (aka.ms/MinecraftEULA) no painel antes de iniciar.

## Etapa 4: IA local
Na seção **IA local** do painel web, o app instala o motor llama.cpp (build oficial para Android arm64, fixado na versão b13141 e conferido por SHA-256),
baixa modelos pequenos do Hugging Face (ou de um link .gguf que você informar), carrega o modelo e abre um chat no próprio painel.
- Só funciona em celulares de 64 bits (arm64). Precisa de uns 300 MB para o motor, mais o tamanho do modelo.
- O motor roda só em 127.0.0.1. O acesso passa pelo hub: o chat do painel usa o PIN e a API para outros apps usa uma chave.
- A API compatível com OpenAI fica em `http://IP-DO-CELULAR:8080/v1` (`/v1/chat/completions`, `/v1/models`) e só responde com a chave, depois de ligada no painel.
- O limite de memória, os núcleos e o modo do hub valem para a IA, e a IA é pausada se o aparelho esquentar.
- O app recusa carregar um modelo que não cabe no limite de memória ou na memória livre.
