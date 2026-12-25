# 初期投入manifest（2026-12-25）

基底jar: `thaumaturgic-legacy-0.5.8-dev-rebundle20261225.jar`
499,153B、SHA-256 `00740c845a384aef2f47fc2f9e2552811f690f8141538328bac63c286ded26e8`
（element-suppressor 0.1.6 同伴、外部configなし）

## ソースの出所

- `src/main/java`: 統合tree（59 java）に以下を補った62 java
  - `Foci.java`: フォーカス説明文/衝撃v4 patch適用版
  - `PrimalArrows.java` / `client/PrimalArrowClient.java`: primal renderer patch版
  - `SuppressionDefaults.java` + `BridgeConfig`/`ThaumaturgicLegacyMod`差分:
    デフォルト抑制536ルールjar内登録patch
  - `Converter.java`: infusion stabilisers変換を含む版
  - `UpgradeSound.java`: jar bytecodeから復元（定数・意味はclassと一致、
    `GolemSealBridge.playUpgradeSound` もjar側の呼び出し形に合わせた）
- `src/main/resources`: jar内resource一式（lang、mods.toml、
  `default_suppression_rules.json` 536件含む）。
  第三者変換PNG（thaumostatic_girdleテクスチャ）は除外。

## 検証（2026-12-25、lead1）

- javac（Temurin JDK 21、`-proc:none`、NeoForge 21.1.268等の
  基準classpath＋JEI＋element-suppressor 0.1.6）: 62 java全て成功。
- 生成132 class中109 classが基底jarとバイト一致。
- 基底jarの実クライアントE2（再束ね時）: 起動・ワールド入場、
  ElementSuppressor ready 536（config 0件）、FATAL 0。

## jarより古いソース（未回収patch、対応を偽らない）

以下はjar側classに新しいpatchが入っており、署名レベルで差がある。
patch作者のソースがこのVMに無く未回収のため、このリポジトリでは
旧ソースのまま。回収でき次第ブランチで差し替える。

- `Converter` / `Converter6`: aspect値マージ（mergeAspectValues等）、
  legacyCustomData引数追加
- `LegacyEssentia` / `LegacyEssentia6`: simulate系（simulateRoom等）、
  ContainerStorage.RevisionState（jarのみに存在するclass）
- `NbtJson`: snbtToJsonMap / warnArrayTags
- `FocusEffects`: notifyRestore
- `trunk/TravelingTrunkEntity` / `trunk/TravelingTrunkMenu`: viewer数管理
- `trunk/client/TravelingTrunkRenderer`: bridge method差

## 未収録・未検証

- seal橋渡し修正（unwrap+EntityInteractSpecific）: p7/p8未確定のため未収録。
- フォーカスv4のTc4FocusCaster spawnShockFx、aspect変換表patch、
  TC6要件可視化/ゴーレム術タブ配線: 基底jarにも未収録（再束ねmanifest参照）。
- trunk_spawner Missing texture: 既知・未修正。
- Primal Arrow射撃、GUI/JEI、フォーカス実cast、ゴーレムAI、production: 未検証。
