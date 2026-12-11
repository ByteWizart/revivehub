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
	"time"

	"github.com/df-mc/dragonfly/server"
	"github.com/df-mc/dragonfly/server/player/chat"
	"github.com/sandertv/gophertunnel/minecraft"
)

func main() {
	port := flag.Int("port", 19132, "porta TCP (sinalização NetherNet) e UDP (RakNet)")
	udp := flag.String("nethernet-udp", "20132", "porta UDP do NetherNet (ou faixa min-max)")
	name := flag.String("name", "CellHost", "nome do servidor")
	auth := flag.Bool("auth", true, "exigir login Xbox Live")
	max := flag.Int("max", 20, "máximo de jogadores (0 = sem limite)")
	raknet := flag.Bool("raknet", true, "aceitar também clientes RakNet (versões antigas)")
	dir := flag.String("dir", ".", "pasta de dados")
	flag.Parse()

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
	uc.Players.MaximumChunkRadius = 12
	uc.Resources.Required = false

	conf, err := uc.Config(log)
	if err != nil {
		fmt.Println("erro de configuração:", err)
		os.Exit(1)
	}
	if *raknet {
		addr := fmt.Sprintf(":%d", *port)
		conf.Listeners = append(conf.Listeners, func(c server.Config) (server.Listener, error) {
			return server.ListenNetwork(c, minecraft.RakNet{}, addr)
		})
	}

	srv := conf.New()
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
