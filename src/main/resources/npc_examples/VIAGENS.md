# Viagens e missões diárias

O registro de viagens `tacznpcs_travel` fica nos dados do Overworld. A opção
`enabled` em `config/tacznpc_travel.json` controla as viagens e começa desligada.
O perfil offline e a ação `move` do loadout também precisam estar habilitados.

## Viagens para biomas

- Cada NPC tem uma rodada automática por amanhecer do Overworld. O primeiro
  exame depois que ele carrega no dia é suficiente. Uma missão em andamento pode
  atravessar vários dias. Concluir a missão deixa o próximo sorteio para o dia
  seguinte. O dia da rodada acompanha o NPC no NBT.
- Com viagens habilitadas, o NPC escolhe a missão de bioma e resolve seu
  destino antes de confirmar a atribuição. Ele percorre o cache na ordem em que
  aparece no save e aceita a primeira posição que bate com o objetivo, a
  dimensão, as distâncias da missão e o raio de 1000 blocos.
- Se a posição faltar, o servidor enfileira uma busca pelo bioma mais próximo.
  O trabalho usa o gerador de biomas, com no máximo uma busca a cada 20 ticks
  do mundo. Se falhar ou o resultado ficar fora das distâncias permitidas,
  outra missão elegível pode ser escolhida na mesma rodada.
- O cache `tacznpcs_biome_destinations` guarda até 128 posições em todo o
  mundo. Cada escolha soma um uso. Quando enche, substitui a entrada menos
  usada, com desempate pela primeira posição na lista. O destino já escolhido
  fica salvo na missão.
- O NPC anda em direção ao destino enquanto estiver carregado. Durante um
  descarregamento normal da entidade, o scheduler guarda seu UUID, estado e
  destino. Quando a chunk do destino estiver pronta para entidades, ele tenta
  reaparecer num ponto próximo e seguro que ainda cumpra a missão. A chegada
  com destino fixo dispensa saldo offline e permite jogadores por perto.
- Os recibos do registro rejeitam cópias antigas da origem. A chegada calcula
  o XP antes de inserir o NPC, para restaurar o mesmo estado se precisar tentar
  a inserção novamente.

## Distâncias por bioma

`config/tacznpc_travel_biomes.json` aceita IDs e tags. O mod preenche chaves
faltantes dos biomas vanilla instalados. Uma entrada `null` herda valores da
tag ou do padrão. Campos definidos pelo ID exato têm prioridade por campo.
A primeira tag configurada que define um campo fornece o valor desse campo.

```json
{
  "defaultMinTravelDistance": 50,
  "defaultMaxTravelDistance": 1000,
  "travelDistancesByBiome": {
    "minecraft:plains": null,
    "#minecraft:is_jungle": { "max": 7000 },
    "#minecraft:is_badlands": { "max": 7000 },
    "minecraft:dark_forest": { "max": 7000 },
    "minecraft:ice_spikes": { "max": 7000 }
  }
}
```

A distância é horizontal e parte da origem da missão. Um
`objective.minTravelDistance` explícito ainda pode exigir um mínimo maior.
O raio de reaproveitamento do cache continua em 1000 blocos. Uma missão de
bioma aceita tags nas listas `targets` e `excludedBiomes`.

## Viagens de estruturas e POIs

Estruturas, POIs e registros antigos sem destino fixo podem procurar um ponto
em chunks já carregadas ao redor dos jogadores. Nesse fluxo, `move` ainda usa
a carteira de pontos offline e a chegada exige um lugar seguro fora de vista.
O comando de retorno procura a origem carregada, segura e fora de observação.

## Configuração e migração

`config/tacznpc_travel.json` é criado no início do servidor:

```json
{
  "enabled": false,
  "blocksPerPoint": 32.0,
  "playerExclusionRadius": 64,
  "intervalTicks": 20,
  "recordsPerPass": 4,
  "sitesPerRecord": 8,
  "arrivalCooldownTicks": 1200
}
```

No fluxo de viagens que usa a carteira, 32 blocos por ponto é o padrão. Com `ticksPerPoint=1200` e `move.cost=1`, 320 blocos custam 12.000 ticks.
São ticks do mundo; o tempo com o servidor desligado não rende crédito.

O arquivo offline existente continua válido. A nova ação herda por padrão
`{"enabled":true,"cost":1,"weight":1}`; pode ser substituída em `offlineActions`
global ou por loadout. O interruptor geral de viagens continua desativado.
`weight` participa da escolha enquanto a entidade está ativa; na descarga há uma
tentativa própria, limitada pelo orçamento global de ações, sem sorteio de peso.

Use `/tacznpcs_reload` para recarregar. Uma configuração inválida mantém a anterior.
Não apague SavedData ou remova o mod enquanto houver viajantes: o registro pode
ser a única cópia atual do inventário. Faça backup antes de testar a migração.
Desativar viagens pausa os viajantes; `recall` continua permitindo retorno.

## Administração

```
/tacznpcs_travel list
/tacznpcs_travel status <uuid>
/tacznpcs_travel recall <uuid>
```

As consultas não carregam a origem. `status` exibe saldo projetado, missão, XP,
dimensão, geração e fase. É uma consulta ao último snapshot do registro: para um
NPC residente, ele pode estar desatualizado até o próximo salvamento da entidade.

## Compilar

Java 21, na raiz do projeto:

```
.\gradlew.bat clean build
```

O wrapper JAR está incluído nesta revisão. As dependências reais estão no
`build.gradle`: NeoForge 21.1.262, TaCZ 1.1.8-hotfix-r7 (ou o JAR local em `libs`),
Player Animator 2.0.1+1.21.1 e ADM 0.8.5. O mod e fontes saem em `build/libs/`.
Há um workflow de build nos fontes para eventual uso futuro no GitHub; ele não foi publicado nem executado nesta entrega.

## Teste em jogo

1. Aplique o patch aos fontes e compile o mod. Inicie o servidor para gerar
   `tacznpc_travel.json` e `tacznpc_travel_biomes.json`.
2. Ative `enabled` na config de viagens e recarregue com `/tacznpcs_reload`.
3. Acompanhe um NPC com missão de bioma e confirme que ele caminha para o
   destino. Descarregue o NPC e visite o destino. Compare o UUID, inventário,
   XP e quantidade de entidades.
4. Reinicie o servidor durante a viagem e visite a origem e o destino. O
   registro precisa restaurar o NPC uma vez, no destino.
5. Para o fluxo de estruturas e POIs, teste também a cobrança de saldo.

O registro de viagem usa substituição atômica do arquivo SavedData. O
armazenamento normal de entidades continua separado.
