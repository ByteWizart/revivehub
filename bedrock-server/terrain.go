package main

import (
	"math"

	"github.com/df-mc/dragonfly/server/block"
	"github.com/df-mc/dragonfly/server/block/cube"
	"github.com/df-mc/dragonfly/server/world"
	"github.com/df-mc/dragonfly/server/world/biome"
	"github.com/df-mc/dragonfly/server/world/chunk"
)

// terrain é um gerador simples com relevo (colinas, oceanos, praias), sem cavernas nem estruturas.
type terrain struct {
	seed                                             int64
	stone, dirt, grass, sand, gravel, water, bedrock uint32
	bPlains, bOcean, bBeach, bDeep                   uint32
}

const seaLevel = 62

func newTerrain(seed int64) *terrain {
	br := world.DefaultBlockRegistry
	return &terrain{
		seed:    seed,
		stone:   br.BlockRuntimeID(block.Stone{}),
		dirt:    br.BlockRuntimeID(block.Dirt{}),
		grass:   br.BlockRuntimeID(block.Grass{}),
		sand:    br.BlockRuntimeID(block.Sand{}),
		gravel:  br.BlockRuntimeID(block.Gravel{}),
		water:   br.BlockRuntimeID(block.Water{Still: true, Depth: 8}),
		bedrock: br.BlockRuntimeID(block.Bedrock{}),
		bPlains: uint32(biome.Plains{}.EncodeBiome()),
		bOcean:  uint32(biome.Ocean{}.EncodeBiome()),
		bBeach:  uint32(biome.Beach{}.EncodeBiome()),
		bDeep:   uint32(biome.DeepOcean{}.EncodeBiome()),
	}
}

func (t *terrain) hash(x, z int) float64 {
	h := uint64(t.seed) ^ uint64(int64(x))*0x9E3779B97F4A7C15 ^ uint64(int64(z))*0xC2B2AE3D27D4EB4F
	h ^= h >> 33
	h *= 0xFF51AFD7ED558CCD
	h ^= h >> 33
	h *= 0xC4CEB9FE1A85EC53
	h ^= h >> 33
	return float64(h>>11) / float64(1<<53)
}

func smooth(f float64) float64 { return f * f * (3 - 2*f) }

func (t *terrain) noise(x, z float64) float64 {
	x0, z0 := math.Floor(x), math.Floor(z)
	fx, fz := smooth(x-x0), smooth(z-z0)
	ix, iz := int(x0), int(z0)
	a := t.hash(ix, iz)
	b := t.hash(ix+1, iz)
	c := t.hash(ix, iz+1)
	d := t.hash(ix+1, iz+1)
	return (a*(1-fx)+b*fx)*(1-fz) + (c*(1-fx)+d*fx)*fz
}

// height devolve a altura da superfície na coluna (x, z).
func (t *terrain) height(x, z int) int {
	fx, fz := float64(x), float64(z)
	// continente (grande escala) + colinas + detalhe
	cont := t.noise(fx/220, fz/220)
	hills := t.noise(fx/60, fz/60)
	detail := t.noise(fx/16, fz/16)
	h := 40 + cont*46 + hills*18 + detail*4
	return int(h)
}

func (t *terrain) GenerateChunk(pos world.ChunkPos, c *chunk.Chunk) {
	min, max := int16(c.Range().Min()), int16(c.Range().Max())
	for x := uint8(0); x < 16; x++ {
		for z := uint8(0); z < 16; z++ {
			wx, wz := int(pos[0])*16+int(x), int(pos[1])*16+int(z)
			h := t.height(wx, wz)
			bio := t.bPlains
			top, under := t.grass, t.dirt
			switch {
			case h < seaLevel-14:
				bio, top, under = t.bDeep, t.gravel, t.gravel
			case h < seaLevel-1:
				bio, top, under = t.bOcean, t.sand, t.sand
			case h <= seaLevel+1:
				bio, top, under = t.bBeach, t.sand, t.sand
			}
			for y := min; y <= max; y++ {
				c.SetBiome(x, y, z, bio)
			}
			c.SetBlock(x, min, z, 0, t.bedrock)
			for y := int(min) + 1; y <= h && y <= int(max); y++ {
				switch {
				case y == h:
					c.SetBlock(x, int16(y), z, 0, top)
				case y >= h-3:
					c.SetBlock(x, int16(y), z, 0, under)
				default:
					c.SetBlock(x, int16(y), z, 0, t.stone)
				}
			}
			for y := h + 1; y <= seaLevel && y <= int(max); y++ {
				c.SetBlock(x, int16(y), z, 0, t.water)
			}
		}
	}
}

func (t *terrain) DefaultSpawn(dim world.Dimension) cube.Pos {
	for r := 0; r < 400; r += 8 {
		h := t.height(r, 0)
		if h > seaLevel {
			return cube.Pos{r, h + 1, 0}
		}
	}
	return cube.Pos{0, seaLevel + 2, 0}
}
