# CellHost

Transforme qualquer celular Android antigo em uma **host real na sua rede local** — sem root, com um aplicativo simples e um painel web completo acessível pelo navegador de outro celular ou PC.

Funciona a partir do **Android 5.0 (Lollipop)** e gerencia servidores de **Arquivos**, **Minecraft Java (PaperMC, com plugins)** e **IA Local (GGUF / API OpenAI)** com proteção automática contra superaquecimento e bateria baixa.

---

## Principais recursos

### 1. Hub & Painel de Controle (App + Web)
- **Painel web na rede local** em HTTP com autenticação por **PIN de 6 dígitos** (com bloqueio temporário após 5 tentativas incorretas).
- **Controle de recursos**: ajuste de memória RAM máxima, quantidade de núcleos de CPU e perfis de energia (*Econômico*, *Equilibrado*, *Máximo*).
- **Acesso de fora da rede**: uma alavanca só, no app e no painel. Sem conta, sem abrir porta no roteador e funciona atrás de CGNAT (4G). Libera o painel por um link https e o Minecraft (porta TCP em bore.pub, sem conta, que tenta manter o mesmo endereço; se cair, usa a Pinggy). Usa túneis gratuitos do Pinggy: o link muda quando reconecta (cerca de uma vez por hora). Continua protegido por PIN.
- **Proteção térmica e de bateria**: pausa automaticamente os servidores quando o aparelho atinge o limite de temperatura (`35–60 °C`) ou cai abaixo da bateria mínima configurada (quando fora do carregador), retomando ao estabilizar.
- **Inicialização e energia**: opção de iniciar o hub automaticamente ao ligar o aparelho (`BOOT_COMPLETED`), manter CPU/Wi-Fi acordados (`WakeLock`) e trocar a porta do painel (`1024–65535`).

### 2. Gerenciador de Arquivos (NAS local)
- Visual de gerenciador de arquivos: árvore de pastas, barra de endereço, voltar/avançar, lista ou ícones com miniaturas.
- Seleção múltipla, menu de contexto, recortar, copiar, colar, arrastar para mover e atalhos de teclado.
- Envio direto para o disco, download de pastas em `.zip` e pré-visualização de imagens, vídeos, áudios e textos.
- Acesso restrito à pasta `CellHost` (ou `RevivaHub`, se já existir).

### 3. Minecraft Java
- PaperMC com instalação automática do Java.
- Abas: console (com cópia de erros), jogadores (OP, expulsar, banir, whitelist), **plugins** (ativar/desativar, enviar `.jar`, buscar e instalar do Modrinth), editor dos arquivos de configuração (server, Paper, Spigot e plugins), backups, todas as propriedades do `server.properties`, opções avançadas (argumentos da JVM, backup e reinício automáticos) e troca de versão.

### 4. IA Local (`llama.cpp`) + API OpenAI (`/v1`)
- Roda modelos `.gguf` no próprio aparelho (requer **Android 9 ou mais novo** e **64 bits `arm64-v8a`**).
- Catálogo de modelos, download por link, chat com resposta em tempo real e API compatível com a da OpenAI.

---

## Como usar

1. Instale e abra o **CellHost** no celular que servirá como host.
2. Conceda a permissão de armazenamento e toque em **Permitir uso contínuo (bateria)** na aba **Painel** para evitar que o Android encerre o serviço em segundo plano.
3. Toque em **Iniciar hub**.
4. Em qualquer navegador na mesma rede Wi-Fi, acesse o endereço exibido no app (ex.: `http://192.168.0.23:8080`) e digite o **PIN**.

---

## Portas utilizadas (rede local)

| Serviço | Porta | Protocolo | Observação |
| :--- | :--- | :--- | :--- |
| Painel Web & API `/v1` | `8080` (configurável) | TCP (HTTP) | Protegido por PIN (painel) e chave Bearer (`/v1`) |
| Minecraft Java | `25565` (configurável) | TCP | Configurável em `server.properties` |

> **Segurança:** o CellHost foi projetado para uso em **rede local (Wi-Fi)**. Não exponha a porta do painel web diretamente na internet sem um túnel seguro.

---

## Como gerar o APK

### Pelo GitHub Actions
1. Envie o repositório para o GitHub.
2. Acesse a aba **Actions** e execute o workflow **Build APK** (ou faça um `push` em `main`/`master`).
3. Baixe o artefato **`reviva-hub-debug`** gerado ao final do build.

### Pelo Android Studio
1. Abra a pasta do projeto no Android Studio.
2. Execute **Build > Build APK(s)** ou `./gradlew assembleDebug`.
3. O APK será gerado em `app/build/outputs/apk/debug/app-debug.apk`.

---

## Estrutura do projeto

- `MainActivity.kt`: tela para ligar o hub; o painel abre dentro do app.
- `HubService.kt`: serviço em primeiro plano e proteção de temperatura e bateria.
- `WebPanel.kt`: servidor HTTP e rotas da API.
- `Ai.kt` / `AiApi.kt`: motor `llama.cpp` e modelos.
- `FileStore.kt`: operações de arquivos.
- `app/src/main/assets/panel/`: painel web (`index.html`, `app.css`, `app.js`, `files.js`, `servers.js`, `ai.js`).
