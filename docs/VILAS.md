# Vilas de NPCs

Este patch parte da versão 2.8.0, commit `deb1797`. Faça uma cópia do mundo antes do primeiro teste. Extraia o ZIP na raiz do projeto, ao lado de `build.gradle`, e recompile. As três estruturas provisórias vão dentro do JAR.

## Como testar

1. Abra um mundo com `mobGriefing` habilitado e um abrigo ocupado por NPCs da facção `villagers`. Para começar do zero, use o loadout `builder` em terreno aberto com carvalhos por perto.
2. Use `/tacznpcs_settlements`. O comando mostra a vila, a fila e as camas de cada casa, as obras compartilhadas, as coordenadas dos projetos e os lotes pendentes de entrega.
3. Espere a conclusão das construções. Na configuração padrão, depois de ter moradia a vila faz a sala de baús, a plantação de árvores e a horta. Moradores de casas diferentes podem trabalhar na mesma obra.
4. Com as duas plantações prontas, confira o estoque, durma até o amanhecer ou use `/time add 24000`. Confira os baús novamente. O comando pode avançar outras rotinas do mundo também.
5. Para testar falta de espaço, encha os quatro baús antes de avançar o dia. Libere um espaço e espere até cinco segundos com a sala carregada. A entrega continua pela quantidade pendente. Salvar e reabrir o mundo preserva esse saldo.

## Território e moradia

Casas da mesma facção na mesma dimensão entram na vila mais próxima em um raio de 40 blocos da origem da primeira casa. Cada casa mantém suas camas e sua fila. A vila compartilha um único prédio de cada tipo de apoio. A migração da 2.8.0 agrupa as casas existentes e preserva seus moradores e obras em andamento.

O limite horizontal de cada template é **15 × 15**. A distância mínima entre centros é 15 blocos em pelo menos um dos eixos horizontais. Como os anexos crescem a partir do canto original, duas construções de 5 × 5 normalmente começam a pelo menos 20 blocos uma da outra. Os cinco blocos adicionais dão espaço para o deslocamento do centro quando o prédio cresce.

Os lotes consideram todas as facções. O terreno precisa estar carregado. Os NPCs podem corrigir um degrau de terra ou grama e preencher desníveis rasos com terra. Água, rocha, construções existentes e terreno mais acidentado podem impedir a obra. Reservar espaço entre prédios mantém outros projetos da vila fora do lote. O jogador continua livre para construir ali.

Se o último nível de uma casa lotar, os NPCs podem redistribuir a fila para outras casas. Um construtor com um perfil de abrigo compatível pode iniciar outra casa na vila quando faltarem vagas.

## Estoque e produção

| Perfil em `config/NpcSchematicsConfig/` | Tipo | Padrão |
| --- | --- | --- |
| `sala_de_baus.json` | `storage` | Quatro baús comuns |
| `plantacao_de_arvores.json` | `tree_farm` | 8 troncos de carvalho por dia |
| `horta.json` | `farm` | 8 trigos, 4 sementes de trigo e 4 cenouras por dia |

Os NPCs usam o que carregam e procuram no estoque os materiais ou troncos que possam virar as tábuas necessárias antes de sair para coletar. Eles vão até o baú para retirar ou devolver itens. Guardam sobras comuns de obra e produtos das plantações. Preservam equipamento, moeda, itens personalizados ou protegidos e entregas separadas de seguidores. Um NPC ferido sem comida pode buscar uma porção para o descanso.

Só contam os baús de `minecraft:chest` nas posições previstas pela sala concluída. Baús trancados, bloqueados, com loot ainda por gerar ou ligados a uma metade externa ficam fora do estoque. Se um baú for removido, recoloque-o na posição original para voltar a usá-lo.

A produção é abstrata. Cada plantação concluída gera um lote no primeiro amanhecer seguinte e em cada dia do mundo principal com moradores. O rendimento independe de visitas, crescimento dos blocos e número de casas. As plantas e árvores da schematic representam a atividade. A produção continua vinculada à obra registrada mesmo se o cenário for desmontado depois. A entrega exige baús válidos e carregados. A vila registra o que falta entregar sem forçar o carregamento dos chunks.

## Configuração

Os exemplos novos são instalados uma vez em pastas antigas. Arquivos existentes ficam intactos. O marcador `.outbuildings-v1` permite apagar um exemplo depois sem que ele reapareça a cada reinício.

Cada JSON aponta para um template vanilla. Por exemplo, `tacznpcs:npc/horta` corresponde a `data/tacznpcs/structure/npc/horta.nbt` dentro do mod ou de um datapack. Para alterar somente o rendimento, edite o campo `dailyProduction` do perfil e execute `/tacznpcs_reload`. As quantidades novas valem para a próxima produção, inclusive em vilas existentes.

```json
{
  "id": "tacznpcs:horta",
  "template": "tacznpcs:npc/horta",
  "type": "farm",
  "factions": ["villagers"],
  "capacity": 0,
  "minResidents": 1,
  "defaultMaterial": "minecraft:oak_planks",
  "dailyProduction": {
    "minecraft:wheat": 8,
    "minecraft:wheat_seeds": 4,
    "minecraft:carrot": 4
  }
}
```

- `dailyProduction` aceita até 32 IDs de itens registrados, com valores inteiros de 0 a 4096 por dia. Zero desativa o produto.
- `minResidents` conta os moradores com cama de todas as casas da vila. `capacity` é zero nos prédios de apoio.
- `factions` e `loadouts` filtram quem pode iniciar a obra. `defaultMaterial`, `materialOverrides` e `positionOverrides` definem o custo de construção.
- Para criar um upgrade, use outro perfil com ID próprio e indique-o em `upgradesTo`. Mantenha o tipo e aumente `minResidents` nas estruturas de apoio. Preserve os baús nas mesmas coordenadas. Em casas, aumente `capacity` e mantenha as camas anteriores. Os três exemplos de apoio incluem só o estágio inicial.

O teste opcional `gradlew.bat -I validation/run-validation.gradle validateVillages` verifica os templates, o agrupamento de casas antigas, os lotes e a persistência dos projetos e saldos.
