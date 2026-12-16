# Dependências locais

Para compilar, copie os JARs do Create Big Pharma, do LesRaisins Tactical Equipments
e do TaCZ da instância Apocalypse para esta pasta.
Use o LRT 0.4.4 ou superior e NeoForge 21.1.233 ou superior na série 21.1.

Para abrir o jogo pelo Gradle, copie também o ParCool e as demais dependências
da mesma instância, como Create e Ponder quando estiverem em JARs separados.

## Teste na instância

O próprio JAR contém os itens, os efeitos, a receita da bandagem e as alterações
dos quatro analgésicos do Big Pharma. A receita de bandagem usa três unidades de
tecido e é carregada quando Marbled's First Aid fornece esse item.
As regras ficam em `config/hiki_medical/`.
Para editar os padrões do projeto, altere `src/main/resources/hiki_medical/defaults.json`.
Cada seção define o conteúdo inicial de um JSON da instância.

No menu **Mods → Hiki Medical → Configurar**, escolha o arquivo, edite as opções
e use **Salvar** para gravar. Listas e grupos permitem abrir cada entrada,
adicionar e remover valores, ou editar o JSON na própria tela. As regras de jogo
salvas nesse menu valem para a instância local após reiniciar. Em multiplayer,
o servidor dedicado usa seus próprios arquivos em `config/hiki_medical/`.

- `/hmedical kit` entrega os consumíveis e o material para coleta de sangue.
- `/hmedical status` informa o tipo sanguíneo e os tempos dos ferimentos.
- `/hmedical apply infection` inicia uma infecção.
- `/hmedical apply severe_infection` inicia uma infecção grave.
- `/hmedical blood 25` aciona o limite padrão de anemia grave.
- Em sobrevivência, use a seringa agachado com uma bolsa vazia no inventário.

O arquivo `infection.json` controla o sorteio e o efeito dos antibióticos.
Por padrão, o tratamento ativo que mais ajuda é aplicado a cada segundo.
Penicilina, Bactimycin, Panacex e Claricef usam as doses em `antibiotic_doses`
de `treatments.json`. A amoxicilina permanece em `doses` para manter as configs existentes.
Os perfis de ação dos cinco antibióticos estão nos JSONs de compostos em
`src/main/resources/data/createbigpharma/createbigpharma/compound/`.
`pharma.json` controla Recovery, os modificadores de estamina do ParCool e os de
recuo do TaCZ Attributes. O ParCool é obrigatório. Os modificadores de recuo são
registrados quando o TaCZ Attributes está instalado.

## Sintomas

Em `symptoms.json`, cada chave de `conditions` é o ID de um efeito que causa
sintomas. Cada entrada informa `symptom` e `level` (1 = I). Use
`stamina_at_most` para o limite de stamina restante entre 0 e 1 e
`infection_timer_at_most` para o limite do timer como fração do máximo da
infecção. Quando várias entradas aplicam o mesmo sintoma, vale o maior nível.

- Anemia aplica Pré-desmaio I abaixo do limite de stamina. Anemia grave aplica II.
- A infecção grave causa Febre, Calafrios e Batimento Acelerado. Na fase
  crítica também causa Pré-desmaio e Enjoo.
- A cada segundo, o timer da Ânsia de Vômito perde tantos segundos quanto seu nível.
  Ao zerar com a causa ativa, o jogador vomita. As perdas de fome e hidratação
  saem direto das barras. A perda de hidratação usa o Thirst Was Taken quando presente.
- O remédio de enjoo do `/hmedical kit` usa `supportive_doses` em `treatments.json`.
  Por padrão a Ação Antiemética I devolve 1 segundo por segundo e a II devolve 3.

Em `client.json`, `presyncope_blackout_ticks` define quantos ticks a tela fica
totalmente preta, além das transições. O padrão é 12 (0,6 s). Use 0 para desligar
o apagão e manter a vinheta. A opção vale só no seu cliente e a duração nova
entra no próximo pulso.

`world.json` define o padrão de `naturalRegeneration` em mundos novos. Mundos
já inicializados usam a gamerule salva. No modo solo ela também pode ser ajustada
na tela de criação.

## Atributos e loot

`attributes.json` configura os quatro atributos de ferimento e sangramento por
item equipado e por entidade. IDs podem ser itens ou entidades do jogo ou tags
com prefixo `#`. Um ponto de resistência reduz a chance em um ponto percentual.
A penetração do atacante remove pontos da resistência correspondente até zero.
A rolagem do sangramento só acontece se o golpe abrir ferida.

`loot.json` controla os baús e os remanescentes médico e bombeiro. Os pesos
originais dos itens não médicos contam como resultados vazios nas novas
rolagens, que são somadas ao loot já existente. Também há um pool raro com
amoxicilina, seringa e bolsas vazias, além da caixa médica dedicada.
Onde outra tabela de loot fornece o mesmo ID, ela tem prioridade sobre o
datapack de fallback do mod.

Pra testar a caixa, use `/loot give @s loot hiki_medical:chests/medical_supplies`.
As chaves `chest_loot_enabled` e `remnants.enabled` controlam as duas fontes.
