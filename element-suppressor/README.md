# Element Suppressor（ライブラリmod）

登録済みmodの要素を、指定した範囲（scope）で「無かったも同然」にする
NeoForge 1.21.1 向けライブラリmod。レジストリ登録は解除しない
（凍結後は解除できず、登録拒否フックも無いため）。登録は残したまま、
要素が表面に出る経路（表示・入手・使用・GUI・変換）を塞ぐ。

想定用途: Thaumcraft（TC4）側のアイテムやGUIが出てこないようにし、
Thaumaturgeとしてしか遊べない形にする。ただし対象は任意のmodid/IDに
使える汎用設計で、既存Legacyの「クリエイティブタブ除去＋JEI非表示
（core-mapped thaumcraft:* のみ）」を一般化したもの。

## ルール（対象 × scope）

1ルール = 対象指定 + scope集合 + 任意の置換先ID + 任意の exempt。

### 対象指定

| 形式 | 意味 |
|---|---|
| `@modid` | そのmod（名前空間）の全要素 |
| `modid:path` | ID完全一致 |
| `modid:wand*` / `modid:*` | glob（`*`=任意長、`?`=1文字） |
| `class:com.example.gui.*` | 完全修飾クラス名へのglob（レジストリIDを持たないGUI画面用、GUI scope専用） |

### scope

| scope | 塞ぐ経路 | 実装 |
|---|---|---|
| `display` | クリエイティブタブ（親＋検索）、JEI材料一覧 | `BuildCreativeModeTabContentsEvent` で除去（置換先があれば代わりに提示）、JEI `removeIngredientsAtRuntime` |
| `acquire` | 拾得 | `ItemEntityPickupEvent.Pre` で拾得不可 |
| `use` | アイテム右クリック、ブロック設置、設置済みブロック/エンティティへの相互作用 | `PlayerInteractEvent` 各種キャンセル、`BlockEvent.EntityPlaceEvent` キャンセル |
| `gui` | メニュー/画面オープン | ブロック右クリック遮断、クライアント `ScreenEvent.Opening` キャンセル（`class:` ルール＋メニュー種別）、サーバー側で開いてしまったメニューを数tick以内に強制close（`PlayerContainerEvent.Open` はキャンセル不可のため） |
| `convert` | インベントリ内スタック、拾得時スタック | 置換先IDがあれば個数＋汎用コンポーネント（下記）を保って置換、無ければ除去/拾得不可。置換先の名前空間は任意（`minecraft:` 等も可） |

scope省略時の既定は `display` / `use` / `gui` の非破壊3種。
`acquire` / `convert` はアイテムを拒否・破壊するため明示指定が必要。

### exempt（例外）

`exempt: true` のルールに一致した要素は、そのscopeでは抑制されない。
広いルール（例 `@thaumcraft` display）から、抑制側にしか無い要素を
残すための穴あけ。exemptは他の全ルールに勝つ。

### 評価意味論

- 抑制 = 一致する非exemptルールの和集合（scopeごと）。
- 置換先 = 登録順で最初に一致した、置換先を持つ convert/display ルール。

## 設定ファイル

`config/element_suppressor.json`（任意の上書き用。無くても自動生成しない）:

```json
{"rules":[
  {"target":"thaumcraft:thaumonomicon","scopes":["display","use","gui","convert"],
   "replacement":"thaumaturge:thaumonomicon"},
  {"target":"@thaumcraft","scopes":["display"]},
  {"target":"thaumcraft:wand*","scopes":["display","use"]},
  {"target":"class:thaumcraft.client.gui.*","scopes":["gui"]},
  {"target":"thaumcraft:tc4_only_thing","scopes":["display","use"],"exempt":true}
]}
```

**config変更はプロセス再起動後にのみ反映される。** 設定ファイルは
mod起動時に1回だけ読まれ、再読込経路は無い。起動後にconfigを
編集・削除・新規配置しても、ワールド再入・統合サーバー再起動・
`/reload` では反映されず、削除したルールも変更前のルールも
プロセス終了まで残る。変更したらゲーム（サーバー）プロセス自体を
再起動すること。

未知のscope名・不正な対象指定はパース全体を失敗させる（タイプミスで
要素が静かに見えたままになるのを防ぐ）。ルート/ルール内の未知キー
（`rule`・`scope`等のtypo）、空の`scopes`配列、`namespace:path`形式で
ない`replacement`、booleanでない`exempt`も同様に失敗させる。ただし
mod起動は止めず、エラーをログに出して設定ルール無しで続行する。
完全重複ルールのdedupeと、同一targetで競合するreplacement（先勝ち）は
WARNログに出る。replacementが自ルールのtargetに一致する自己参照
（glob自己一致・`@modid`の同一名前空間への差し戻し含む）と、同scope
（DISPLAY/CONVERT）でreplacement自体が別ルールに抑制される連鎖・循環の
入口も、登録時にWARNになる（exemptで救済される場合は除く）。挙動は
変えない（変換は従来どおり1段のみ）ので、警告が出たらconfigの
replacement指定ミスを疑うこと。item/blockどちらのレジストリにも無いリテラルtarget・
replacement IDはready時（common setup）にWARNになる（`@modid`・glob・
`class:`は対象外）。

## Java API

他modは自分のmodコンストラクタから登録する
（`neoforge.mods.toml` で `element_suppressor` に対して
`ordering="AFTER"` を宣言）。評価はタブ構築・JEI runtime・相互作用時
なので、コンストラクタ時点の登録で間に合う。

```java
SuppressionRegistry.register(TargetRule.mod("thaumcraft")
        .scopes(Scope.DISPLAY, Scope.USE, Scope.GUI).build());
SuppressionRegistry.register(TargetRule.of("thaumcraft:thaumonomicon")
        .scopes(Scope.DISPLAY, Scope.CONVERT)
        .replacement("thaumaturge:thaumonomicon").build());
SuppressionRegistry.register(TargetRule.of("thaumcraft:tc4_only")
        .scopes(Scope.DISPLAY).exempt(true).build());

// 判定だけ使いたい場合（データ保持変換など自前処理用）
boolean hidden = ElementSuppressor.isSuppressed(id, Scope.DISPLAY);
```

## できないこと（明示）

- **登録解除はできない。** レジストリには要素が残る。`/give` 等の
  コマンド、他modの直接参照、データパックからの参照は生きている。
  塞ぐのは上表の表面経路のみ。
- **既存ワールドに配置済みのブロックは消えない。** use/gui遮断で
  開けなくはできるが、ブロック自体・block entity・中身は残る。
  撤去はワールド変換側の仕事。
- **レシピ/lootテーブル自体の除去は核に含まない。** acquireは拾得遮断
  まで。クラフト・ドロップ生成を止めるにはデータパック上書き
  （空レシピ/条件付きloot）か、対象mod側のフックが別途必要。
  生成されても display/use/convert で表面には出ない。
- **convertが引き継ぐのは汎用バニラコンポーネントのみ。**
  引き継ぐ: `minecraft:damage`（置換先が耐久持ちの場合のみ、置換先の
  最大耐久でクランプ）、`unbreakable`、`enchantments`、
  `stored_enchantments`、`custom_name`、`lore`、`repair_cost`、
  `dyed_color`、`trim`、`enchantment_glint_override`。
  エンチャントは置換先への適用可否を検査せずそのまま移す
  （非対応なら効果が無いだけで、データは失われない）。
  引き継がない: `custom_data` / `entity_data` / `block_entity_data` /
  `bucket_entity_data` とmod登録コンポーネント全般（mod固有データ）、
  `container` / `bundle_contents` / `charged_projectiles`（内容物）、
  `attribute_modifiers` / `tool` / `food` / `max_damage` /
  `max_stack_size` / `rarity` / `item_name`（置換先自体の素性）、
  `custom_model_data`（置換先のモデル述語が異なる）、
  `profile` / `map_*` / `banner_patterns` / `block_state` 等の
  同一性・内容物系、`can_place_on` / `can_break`。
  mod固有データの保持変換（foci/essentia等）は所有mod側で
  `isSuppressed()` を使って実装すること（Legacy方式）。
  DISPLAYのタブ置換提示はテンプレート表示のため引き継ぎを行わない。
- **JEI以外の表示経路**（他modのカタログ画面、検索mod等）は
  個別対応が要る。`class:` ルールで画面自体は塞げる。
- **エンティティのスポーン抑制は含まない。** 対象はアイテム/ブロック/
  メニュー/画面。スポーンは別途（spawn eggのdisplay/use遮断は可能）。
- クライアント側の遮断は表示・操作の遮断であり、サーバー権威の
  代替ではない（use/gui/convertはサーバー側でも判定する）。

## ビルド・検証

`./build.sh` — Gradleを使わず javac 直接ビルド（この環境ではGradle
デーモンが動かないため）。Mojangマッピング済みMinecraft jar＋
NeoForge 21.1.268 実jarに対してコンパイルし、純Java核
（マッチャ/レジストリ/設定パース）の単体テスト `CoreTest` を実行、
jarを `build/libs/element-suppressor-0.1.1.jar` に作る。
JEI/Distは compile-only stub（`stubs/`、シグネチャはLegacy 0.5.7
バイトコード由来）で、jarには入らないことをbuild.shが検査する。

注意: クリエイティブタブの除去/追加は、通常の開発環境では
NeoForgeのアクセストランスフォーマで公開された
`event.remove(stack, CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS)`
の直接呼び出しになる。本ビルドは未パッチのmerged jarに対して
コンパイルするため反射経由になっている（挙動は同じ）。
統合時に直接呼び出しへ置換してよい。

## 未検証（E2分離）

実クライアントでのタブ/JEI表示、GUI遮断の実挙動、メニュー強制closeの
体感、JEI実jarでのstubシグネチャ照合は未検証。本成果物は
javac検証＋単体テストまでの静的成果であり、実機E2は別担当。
