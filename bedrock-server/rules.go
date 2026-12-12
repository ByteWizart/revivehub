package main

import (
	"bufio"
	"os"
	"strconv"
	"strings"
	"time"

	"github.com/df-mc/dragonfly/server/entity"
	"github.com/df-mc/dragonfly/server/player"
	"github.com/df-mc/dragonfly/server/world"
	"github.com/go-gl/mathgl/mgl64"
)

// props lê o server.properties (chave=valor) que o painel do CellHost grava.
type props map[string]string

func readProps(path string) props {
	p := props{}
	f, err := os.Open(path)
	if err != nil {
		return p
	}
	defer f.Close()
	sc := bufio.NewScanner(f)
	for sc.Scan() {
		l := strings.TrimSpace(sc.Text())
		if l == "" || l[0] == '#' || l[0] == '!' {
			continue
		}
		k, v, ok := strings.Cut(l, "=")
		if !ok {
			continue
		}
		p[strings.TrimSpace(k)] = strings.TrimSpace(v)
	}
	return p
}

func (p props) str(k, def string) string {
	if v, ok := p[k]; ok {
		return v
	}
	return def
}

func (p props) boolean(k string, def bool) bool {
	switch strings.ToLower(p[k]) {
	case "true":
		return true
	case "false":
		return false
	}
	return def
}

func (p props) num(k string, def int) int {
	if v, err := strconv.Atoi(p[k]); err == nil {
		return v
	}
	return def
}

// rules são as regras de jogo (como as gamerules do Bedrock).
type rules struct {
	pvp, hardcore, keepInventory           bool
	fallDamage, fireDamage, drowningDamage bool
	explosionDamage, hunger, naturalRegen  bool
}

func loadRules(p props) rules {
	return rules{
		pvp:             p.boolean("pvp", true),
		hardcore:        p.boolean("hardcore", false),
		keepInventory:   p.boolean("keep-inventory", false),
		fallDamage:      p.boolean("fall-damage", true),
		fireDamage:      p.boolean("fire-damage", true),
		drowningDamage:  p.boolean("drowning-damage", true),
		explosionDamage: p.boolean("explosion-damage", true),
		hunger:          p.boolean("hunger", true),
		naturalRegen:    p.boolean("natural-regeneration", true),
	}
}

// gameHandler aplica as regras a cada jogador.
type gameHandler struct {
	player.NopHandler
	r rules
}

func (h *gameHandler) HandleHurt(ctx *player.Context, _ *float64, _ bool, _ *time.Duration, src world.DamageSource) {
	switch s := src.(type) {
	case entity.AttackDamageSource:
		if _, ok := s.Attacker.(*player.Player); ok && !h.r.pvp {
			ctx.Cancel()
		}
		return
	case entity.FallDamageSource:
		if !h.r.fallDamage {
			ctx.Cancel()
		}
		return
	case entity.DrowningDamageSource:
		if !h.r.drowningDamage {
			ctx.Cancel()
		}
		return
	case entity.ExplosionDamageSource:
		if !h.r.explosionDamage {
			ctx.Cancel()
		}
		return
	}
	if src.Fire() && !h.r.fireDamage {
		ctx.Cancel()
	}
}

func (h *gameHandler) HandleFoodLoss(ctx *player.Context, _ int, _ *int) {
	if !h.r.hunger {
		ctx.Cancel()
	}
}

func (h *gameHandler) HandleHeal(ctx *player.Context, _ *float64, src world.HealingSource) {
	if _, ok := src.(entity.FoodHealingSource); ok && !h.r.naturalRegen {
		ctx.Cancel()
	}
}

func (h *gameHandler) HandleDeath(_ *player.Player, _ world.DamageSource, keepInv *bool) {
	*keepInv = h.r.keepInventory
}

func (h *gameHandler) HandleRespawn(p *player.Player, _ *mgl64.Vec3, _ **world.World) {
	if h.r.hardcore {
		p.Message("Hardcore: você morreu e agora só pode assistir.")
		p.SetGameMode(world.GameModeSpectator)
	}
}
