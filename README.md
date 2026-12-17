# casusbelli

SiegeWar に「**開戦には戦争事由か相手の承諾が要る**」というルールを足すプラグイン。

SiegeWar 本体は casus belli を持っていない。旧 NationSystem にはあったので、
その考え方と実装（相互戦闘の除外、条件付き UPDATE での消費）を引き継いでいる。

## 何をするか

`PreSiegeWarStartEvent` を掴んで、次のどちらも無ければ**包囲を止める**。成立したら1件消費する。

| # | 条件 |
|---|---|
| ① | 攻撃国に属するどれかの町が、対象の町への**有効な事由**を持っている |
| ② | 対象の町が `/war accept` で**承諾**した |

**国の有無を問わず判定する。** SiegeWar 本体は `StartConquestSiege.allowSiegeOrThrow` の
敵対宣言チェックを `if (targetTown.hasNation())` の中に置いているため、
**無所属の町は敵対宣言なしで攻撃できてしまう**。この穴もここで塞がる。

反乱（`REVOLT`）は宗主国からの独立なので対象外。

## 事由の出どころ

| 種別 | 発生条件 |
|---|---|
| `PK` | 他の町の住民に、自分の町の住民が殺された |
| `ADMIN` | `/waradmin grant` |
| `CONSENT` | `/war request` → 相手の町長が `/war accept` |

**相互戦闘は事由にならない。** 被害者が直近 60 秒以内に加害者を殴っていたら除外する
（`CombatTracker`）。合意の上の殴り合いで事由が湧かないようにするため。
乱闘では双方向に記録が付くので、どちらが死んでも事由なしになる。これは意図どおり。

## なぜ町単位で持つのか

SiegeWar の包囲は「国 → 町」だが、旧 NationSystem の「国」は移行で Towny の「町」に
なった。事由も**町単位**で持てば旧データをそのまま引き継げる。
攻撃可否は「攻撃国に属するどれかの町が事由を持っているか」で見る。

町名を鍵にしているので、**改名すると追跡できなくなる**。追う必要が出たら uuid 列を足すこと。

## 旧データの取り込み

起動時に `nation_casus_belli` の未消費・期限内のものを取り込む
（`legacy.import-on-enable`）。`legacy_id` を UNIQUE にしてあるので二重取り込みはしない。
手動なら `/waradmin import`。

## コマンド

```
/war list                    自国が持つ事由の一覧
/war request <町>            開戦を申し込む（国王のみ）
/war accept  <相手の国>      申し込みを承諾する（町長のみ）
/war deny    <相手の国>      断る

/waradmin list               有効な事由を全部出す
/waradmin grant <町> <町>    手で付ける（重複制限・保有上限を無視）
/waradmin revoke <id>        取り消す
/waradmin import             旧データを取り込む
```

申し込み（返事待ち）は**メモリだけ**に持つ。再起動で消えるが、
承諾済みの許可は DB にあるので消えない。申し込み直せばよい。

## 設定

`config.yml` を参照。主なもの:

- `casus.expire-days` 事由の有効期限（既定 30日）
- `casus.dedupe-hours` 連続 PK での量産防止（既定 6時間）
- `casus.stock-limit` 同じ相手への同時保有上限（既定 5）
- `casus.mutual-combat-window-seconds` 相互戦闘とみなす窓（既定 60秒）
- `consent.expire-hours` 承諾で出す許可の有効期限（既定 48時間）

**DB の接続情報は空のまま同梱している。** 配置時に本番の値を入れること。
このリポジトリに本番の認証情報を書かない。

## ビルド

```bash
bash build.sh        # dist/casusbelli-<version>.jar が出る
```

`libs/` に Towny・SiegeWar・guava の jar を置くこと。
paper-api と adventure 一式は `../NationSystem/libs/` を借りる。
guava は paper-api の注釈解決に要る（無いと
`com.google.common.base.Function のクラス・ファイルが見つかりません` で落ちる）。
MySQL ドライバは同梱しない。Paper が展開したものを実行時に拾う。

## まだ検証していないこと

**実サーバーで動かしていない。** コンパイルが通っただけ。最低限これを確認すること:

- 事由が無い状態でバナーを置いて、包囲が止まり理由が出るか
- `/waradmin grant` してから包囲が通り、事由が消費されるか
- PK で事由が付くか、殴り返していた場合に付かないか
- `/war request` → `/war accept` で開戦できるか
- 旧データ34件が取り込まれるか（本番の `nation_casus_belli` を参照）
