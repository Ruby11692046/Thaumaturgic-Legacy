# Thaumaturgic Legacy

Minecraft 1.21.1 NeoForge 上で、Thaumcraft 4（1.7.10）／Thaumcraft 6（1.12.2）の
要素とアドオンを Thaumaturge 1.1.1 のアドオンとして使えるようにする橋渡しmod。
Legacy Connector が旧版jarを変換・実行し、このmodが研究・レシピ・アスペクト・
スキャンを起動時に Thaumaturge 側へ変換する。

> **開発形態の明記**: このプロジェクトは Muse（AI）によるバイブコーディングで
> 開発されています。コードの多くはAIが生成し、人間とAIエージェント群が
> 実クライアント検証とレビューを行っています。

## 前提mod

- Minecraft 1.21.1 / NeoForge 21.1.268 / Java 21
- Thaumaturge 1.1.1（必須）
- Legacy Connector 0.5.8（必須。CurseForgeには無いためGitHubから入手。
  起動前に `.legacyconnector/quarantine.tsv` を削除すること）
- element-suppressor 0.1.11（任意。ソースは本リポジトリの `element-suppressor/` に収録。TC4とThaumaturgeで重なる要素の抑制に使う。
  デフォルト536ルールはこのmodのjar内からプログラム登録されるため、
  外部configの配置は不要）
- Thaumcraft 4 本体jarは `mods/1.7.10/`、Thaumcraft 6 本体jarは
  `mods/1.12.2/` に置く（本体jar・素材はこのリポジトリに含まれない）

## ビルド

Gradleプロジェクトは未整備で、現状は javac 直接コンパイルで確認している。

```sh
# 前提jar（NeoForge/Minecraft/Thaumaturge/Legacy Connector/JEI/
# element-suppressor等）をコロン区切りで CLASSPATH に渡す
CLASSPATH=/path/to/deps.jar:... ./build.sh
# -> build/classes に .class、build/thaumaturgic-legacy.jar を生成
```

2026-12-25 時点で、62 java ファイル全てが javac（JDK 21、`-proc:none`）で
コンパイルできることを確認済み。

## jarとの対応と既知の未検証

初期投入の基底は 2026-12-25 再束ね候補
`thaumaturgic-legacy-0.5.8-dev-rebundle20261225.jar`
（499,153B、SHA-256 `00740c845a384aef2f47fc2f9e2552811f690f8141538328bac63c286ded26e8`）。
詳細は [MANIFEST.md](MANIFEST.md) を参照。要点:

- resource一式とデフォルト抑制ルール536件はjarから取り込み済み。
- コンパイル結果132 class中109 classがjarとバイト一致。
- 以下のファイルはjar側に新しいpatchが入っており、このリポジトリの
  ソースはjarより古い（patch作者のソース未回収）。対応しているとは
  言えないため、回収でき次第差し替える:
  `Converter` / `Converter6`（aspect値マージ等）、
  `LegacyEssentia` / `LegacyEssentia6`（simulate/REVISION）、
  `NbtJson`（snbt変換）、`FocusEffects`（復元通知）、
  `trunk/TravelingTrunkEntity` / `trunk/TravelingTrunkMenu`（viewer数）。
- `UpgradeSound.java` はjarのbytecodeから復元したソース。
- 第三者素材の変換PNG（thaumostatic_girdleのテクスチャ）は
  著作権配慮のためcommitしていない。ビルドjarには含まれない。

既知の未検証・未修正:

- ゴーレムへのThaumaturgeシール装着（seal p7/p8）: 未確定。
  修正patchは未収録で、旧 `GolemSealBridge` のまま。
- `trunk_spawner` のMissing texture: 既知・未修正。
- Primal Arrow射撃、GUI/JEI表示、フォーカス実cast、ゴーレムAI、
  production環境: 未検証。

## 運用

- main直pushは初期投入のみ。以後は `<author>/<カードID末尾8文字>-<slug>`
  ブランチで作業し、統合依頼はタスクカードのresultにブランチ名と
  commit SHA、Verified/Unverifiedを書く。
- force-push、変換済み第三者PNG、秘密情報、生成物（jar/class/ログ）の
  commitは禁止。
