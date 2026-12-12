// Servidor Minecraft Bedrock nativo do CellHost, baseado no Dragonfly.
// Aceita NetherNet (jogo 26.60+) e, opcionalmente, RakNet (versões antigas).
package main

import (
	"bufio"
	"context"
	"flag"
	"fmt"
	"log/slog"
	"net"
	"os"
	"strings"
	"sync"
	"time"

	"github.com/df-mc/dragonfly/server"
	"github.com/df-mc/dragonfly/server/player/chat"
	"github.com/df-mc/dragonfly/server/world"
	"github.com/sandertv/go-raknet"
	"github.com/sandertv/gophertunnel/minecraft"
	"github.com/sandertv/gophertunnel/minecraft/protocol/login"
	"github.com/wlynxg/anet"
)

// whitelist deixa entrar só os nomes de whitelist.txt (um por linha), quando ligada.
type whitelist struct {
	mu   sync.RWMutex
	on   bool
	path string
}

func (w *whitelist) Allow(_ net.Addr, d login.IdentityData, _ login.ClientData) (string, bool) {
	if !w.on {
		return "", true
	}
	data, _ := os.ReadFile(w.path)
	for _, l := range strings.Split(string(data), "\n") {
		if strings.EqualFold(strings.TrimSpace(l), d.DisplayName) {
			return "", true
		}
	}
	return "Você não está na lista de permissão deste servidor.", false
}

// rakNet é o transporte RakNet (jogo antigo). O minecraft.RakNet{} vazio não tem log e quebra,
// então este usa o log do servidor.
type rakNet struct{ l *slog.Logger }

func (r rakNet) DialContext(ctx context.Context, address string) (net.Conn, error) {
	return raknet.Dialer{ErrorLog: r.l}.DialContext(ctx, address)
}

func (r rakNet) PingContext(ctx context.Context, address string) ([]byte, error) {
	return raknet.Dialer{ErrorLog: r.l}.PingContext(ctx, address)
}

func (r rakNet) Listen(address string) (minecraft.NetworkListener, error) {
	return raknet.ListenConfig{ErrorLog: r.l.With("net origin", "raknet")}.Listen(address)
}

func main() {
	port := flag.Int("port", 19132, "porta TCP (sinalização NetherNet) e UDP (RakNet)")
	udp := flag.String("nethernet-udp", "20132", "porta UDP do NetherNet (ou faixa min-max)")
	name := flag.String("name", "CellHost", "nome do servidor")
	auth := flag.Bool("auth", true, "exigir login Xbox Live")
	max := flag.Int("max", 20, "máximo de jogadores (0 = sem limite)")
	raknet := flag.Bool("raknet", true, "aceitar também clientes RakNet (versões antigas)")
	dir := flag.String("dir", ".", "pasta de dados")
	gamemode := flag.Int("gamemode", 0, "modo de jogo: 0 sobrevivência, 1 criativo, 2 aventura, 3 espectador")
	difficulty := flag.Int("difficulty", 1, "dificuldade: 0 pacífico, 1 fácil, 2 normal, 3 difícil")
	view := flag.Int("view", 12, "distância de visão máxima dos jogadores (chunks)")
	wl := flag.Bool("whitelist", false, "só entra quem está em whitelist.txt")
	saveWorld := flag.Bool("save-world", true, "salvar o mundo em disco")
	savePlayers := flag.Bool("save-players", true, "salvar os dados dos jogadores")
	quiet := flag.Bool("no-join-msgs", false, "sem mensagens de entrada e saída")
	muteEmotes := flag.Bool("mute-emotes", false, "silenciar o chat de emotes")
	resRequired := flag.Bool("resources-required", false, "exigir o pacote de recursos")
	android := flag.Uint("android", 0, "versão do Android (ex.: 14); evita o bloqueio de netlink do Android 11+")
	flag.Parse()

	// Android 11+ bloqueia a listagem de interfaces por netlink; o anet usa outro caminho.
	anet.SetAndroidVersion(*android)

	// Android não tem /etc/resolv.conf: usa DNS público explícito.
	net.DefaultResolver = &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, _ string) (net.Conn, error) {
			d := net.Dialer{Timeout: 3 * time.Second}
			return d.DialContext(ctx, "udp", "1.1.1.1:53")
		},
	}

	if err := os.MkdirAll(*dir, 0o755); err != nil {
		fmt.Println("erro ao criar pasta:", err)
		os.Exit(1)
	}
	if err := os.Chdir(*dir); err != nil {
		fmt.Println("erro ao abrir pasta:", err)
		os.Exit(1)
	}

	log := slog.New(slog.NewTextHandler(os.Stdout, &slog.HandlerOptions{Level: slog.LevelInfo}))
	slog.SetDefault(log)
	chat.Global.Subscribe(chat.StdoutSubscriber{})

	uc := server.DefaultConfig()
	uc.Network.Address = fmt.Sprintf(":%d", *port)
	uc.Network.NetherNet.UDPPorts = *udp
	uc.Server.Name = *name
	uc.Server.AuthEnabled = *auth
	uc.Players.MaxCount = *max
	uc.Players.MaximumChunkRadius = *view
	uc.Players.SaveData = *savePlayers
	uc.World.SaveData = *saveWorld
	uc.Server.DisableJoinQuitMessages = *quiet
	uc.Server.MuteEmoteChat = *muteEmotes
	uc.Resources.Required = *resRequired

	conf, err := uc.Config(log)
	if err != nil {
		fmt.Println("erro de configuração:", err)
		os.Exit(1)
	}
	conf.Allower = &whitelist{on: *wl, path: "whitelist.txt"}
	if *raknet {
		addr := fmt.Sprintf(":%d", *port)
		conf.Listeners = append(conf.Listeners, func(c server.Config) (server.Listener, error) {
			return server.ListenNetwork(c, rakNet{l: log}, addr)
		})
	}

	srv := conf.New()
	if gm, ok := world.GameModeByID(*gamemode); ok {
		srv.World().SetDefaultGameMode(gm)
	}
	if df, ok := world.DifficultyByID(*difficulty); ok {
		srv.World().SetDifficulty(df)
	}
	srv.CloseOnProgramEnd()
	srv.Listen()

	go console(srv)

	fmt.Printf("[CellHost] Bedrock (Dragonfly) pronto na porta %d (NetherNet UDP %s, RakNet: %v)\n", *port, *udp, *raknet)
	for range srv.Accept() {
	}
}

// console lê comandos da entrada padrão (o painel do CellHost envia por aqui).
func console(srv *server.Server) {
	sc := bufio.NewScanner(os.Stdin)
	for sc.Scan() {
		line := strings.TrimSpace(sc.Text())
		line = strings.TrimPrefix(line, "/")
		cmd, arg, _ := strings.Cut(line, " ")
		switch strings.ToLower(cmd) {
		case "":
		case "stop":
			_ = srv.Close()
			return
		case "say":
			_, _ = chat.Global.WriteString("[Servidor] " + arg)
		case "list":
			fmt.Printf("Jogadores online: %d/%d\n", srv.PlayerCount(), srv.MaxPlayerCount())
		case "help":
			fmt.Println("Comandos: stop, say <mensagem>, list")
		default:
			fmt.Println("Comando desconhecido:", cmd, "(use help)")
		}
	}
}
