# CellHost

Transforme qualquer celular Android antigo em uma **host real na sua rede local** — sem root, com interface escura nativa e painel web completo acessível pelo navegador de outro celular ou PC.

Funciona a partir do **Android 5.0 (Lollipop)** e gerencia servidores de **Arquivos**, **Minecraft (Java + Bedrock)** e **IA Local (GGUF / API OpenAI)** com proteção automática contra superaquecimento e bateria baixa.

---

## Principais recursos

### 1. Hub & Painel de Controle (App + Web)
- **Painel web na rede local** em HTTP com autenticação por **PIN de 6 dígitos** (com bloqueio temporário após 5 tentativas incorretas).
- **Controle de recursos**: ajuste de memória RAM máxima, quantidade de núcleos de CPU e perfis de energia (*Econômico*, *Equilibrado*, *Máximo*).
- **Acesso externo (fora da rede local)**: opção nas configurações para liberar o painel (e opcionalmente o servidor Minecraft Java) pela internet usando **Túnel Público HTTPS/TCP** (funciona no 4G/Wi-Fi mesmo atrás de CGNAT) ou **UPnP automático no roteador**, mantendo proteção por PIN.
- **Proteção térmica e de bateria**: pausa automaticamente os servidores quando o aparelho atinge o limite de temperatura (`35–60 °C`) ou cai abaixo da bateria mínima configurada (quando fora do carregador), retomando ao estabilizar.
- **Inicialização e energia**: opção de iniciar o hub automaticamente ao ligar o aparelho (`BOOT_COMPLETED`), manter CPU/Wi-Fi acordados (`WakeLock`) e trocar a porta do painel (`1024–65535`).

### 2. Servidor de Arquivos (NAS local)
- Interface web amigável estilo nuvem com **barra de espaço livre**, **breadcrumbs clicáveis**, **busca** e **ordenação** por nome, tamanho ou data.
- **Envio por arrastar e soltar (Drag & Drop)** com barra de progresso em tempo real.
- **Pré-visualização no navegador** de imagens, vídeos, áudios e arquivos de texto/código/configuração, além de download, renomeação, exclusão e criação de pastas.
- Isolamento estrito na pasta `CellHost` (ou `RevivaHub` legado) do armazenamento, bloqueando acessos fora dela.

### 3. Minecraft Host (PaperMC + Bedrock)
- Painel estilo host profissional com **status ao vivo**, **uptime**, alocação de RAM/núcleos e cópia rápida de **IP Java (`25565`)** e **Bedrock (`19132 UDP`)**.
- **Instalação automática** do **PaperMC** e do runtime **Java** adequado para a versão escolhida (com verificação SHA-256).
- **Suporte cross-play Bedrock** em 1 clique via **Geyser + Floodgate**.
- **Console ao vivo** com destaque de erros/avisos, comandos rápidos (`list`, `tps`, `save-all`, clima/hora) e gerenciamento de jogadores online (**OP / Kick**).
- **Gerenciador de Plugins**: envie arquivos `.jar` direto pelo navegador e remova plugins facilmente.
- **Backups de mundo**: crie, baixe (`.zip`) e gerencie backups em `backups/`.
- **Editor completo de `server.properties`**: MOTD, limite de jogadores, dificuldade, modo de jogo, PvP, hardcore, voo, blocos de comando, `online-mode` e whitelist.

### 4. IA Local (`llama.cpp`) + API OpenAI (`/v1`)
- Roda modelos `.gguf` offline diretamente no aparelho (requer dispositivo **64 bits `arm64-v8a`**).
- **Catálogo integrado** (Qwen3, Gemma 3) + download de qualquer modelo `.gguf` por URL HTTPS, com indicador de compatibilidade com a RAM disponível.
- **Chat em streaming** no painel web com perfis de sistema, controle de criatividade (*temperature*), tamanho de contexto (`512–8192`), limite de tokens, botão de parar geração, contagem de `tokens/s` e exportação em `.md`.
- **API compatível com OpenAI (`/v1`)** na rede local protegida por chave Bearer (`rv-...`), pronta para conectar clientes externos como Open WebUI, Continue ou scripts `curl`/Python.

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
| Minecraft Bedrock (Geyser) | `19132` | UDP | Ativado opcionalmente no painel Minecraft |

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

- `app/src/main/java/app/reviva/hub/MainActivity.kt` — Interface Android nativa em tema escuro com abas (*Painel*, *Recursos*, *Ajustes*).
- `app/src/main/java/app/reviva/hub/HubService.kt` — Serviço em primeiro plano, `WakeLock`/`WifiLock` e monitoramento térmico/bateria.
- `app/src/main/java/app/reviva/hub/WebPanel.kt` — Servidor HTTP embarcado (`NanoHTTPD`), autenticação, streaming e proxy `/v1`.
- `app/src/main/assets/panel/index.html` — Painel web completo em modo escuro.
- `app/src/main/java/app/reviva/hub/FileStore.kt` — Gerenciador de arquivos seguro com isolamento de diretório.
- `app/src/main/java/app/reviva/hub/Mc.kt` / `McApi.kt` — Gerenciamento completo do servidor PaperMC, plugins, backups e console.
- `app/src/main/java/app/reviva/hub/Ai.kt` / `AiApi.kt` — Motor `llama.cpp`, download de modelos `.gguf` e gerenciamento da IA local.
