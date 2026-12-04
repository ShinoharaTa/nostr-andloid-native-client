import { type CSSProperties, useState } from "react";
import type { MediaItem } from "../../lib/media";
import styles from "./ImageGrid.module.css";
import { Thumb } from "./Thumb";

/** [#1069] 1 枚表示の高さの上限（px）。縦長の画像はこの高さに合わせて幅が細くなる */
export const SINGLE_MAX_HEIGHT = 420;

/**
 * 投稿画像の並べ方（ネイティブの NoteImages.kt）。
 *  - 1 枚: 切り抜かず全体を出す（#1069）。枠は画像の縦横比どおりで、幅は全幅まで・高さは 420px まで、左寄せ。
 *    imeta の dim があれば読み込む前から枠が決まる。無ければ高さ 200px の仮の枠で読み、読めた時点で決め直す
 *    （読めた比は URL ごとに覚え、次に描くときは最初からその枠にする）
 *  - 2〜9 枚: 正方形のグリッド（2 / 4 枚は 2 列、それ以外は 3 列）
 *  - 10 枚以上: 140px 角の横スクロール
 */
export function ImageGrid({ images, onOpen }: { images: MediaItem[]; onOpen: (index: number) => void }) {
  const total = images.length;
  if (total === 0) return null;
  // 同じ位置で画像が替わったら、前の画像の比を持ち越さない
  if (total === 1) return <SingleImage key={images[0].url} image={images[0]} onOpen={onOpen} />;

  if (total >= 10) {
    return (
      <div className={styles.carousel}>
        {images.map((image, index) => (
          <Thumb
            key={image.url}
            item={image}
            proxyWidth={280}
            index={index}
            total={total}
            onOpen={onOpen}
            className={styles.slide}
          />
        ))}
      </div>
    );
  }

  const columns = total === 2 || total === 4 ? styles.cols2 : styles.cols3;
  return (
    <div className={`${styles.grid} ${columns}`}>
      {images.map((image, index) => (
        <Thumb
          key={image.url}
          item={image}
          proxyWidth={400}
          index={index}
          total={total}
          onOpen={onOpen}
          className={styles.cell}
        />
      ))}
    </div>
  );
}

/** [#1069] 読み込めた画像の縦横比（URL ごと）。行が画面外に出て描き直されても、仮の枠から始めて高さが跳ねないように覚える */
const loadedRatios = new Map<string, number>();
const LOADED_RATIOS_MAX = 500;

/** 覚えた縦横比（テスト用に消せる） */
export function clearLoadedRatiosForTest() {
  loadedRatios.clear();
}

function rememberRatio(url: string, ratio: number) {
  loadedRatios.delete(url);
  loadedRatios.set(url, ratio);
  // 古いものから捨てる（Map は入れた順）
  if (loadedRatios.size > LOADED_RATIOS_MAX) {
    const oldest = loadedRatios.keys().next().value;
    if (oldest !== undefined) loadedRatios.delete(oldest);
  }
}

/** imeta の dim と実際の画像の縦横比がこれ以上ずれていたら、実際の方を使う（EXIF の回転を考えていない dim など） */
const DIM_MISMATCH = 0.1;

/**
 * [#1069] 1 枚表示の枠の縦横比。読み込めた画像の比（覚えていればそれ）を優先し、まだなら imeta の dim。
 * dim の比が実際と大きく違う（縦写真なのに横長の dim）ときは、読み込めた時点で実際の比に直す。
 */
export function singleImageRatio(dimRatio: number | null, loaded: number | null): number | null {
  if (loaded === null) return dimRatio;
  if (dimRatio === null) return loaded;
  return Math.abs(loaded / dimRatio - 1) > DIM_MISMATCH ? loaded : dimRatio;
}

function SingleImage({ image, onOpen }: { image: MediaItem; onOpen: (index: number) => void }) {
  const dimRatio = image.dim && image.dim.w > 0 && image.dim.h > 0 ? image.dim.w / image.dim.h : null;
  const [loadedRatio, setLoadedRatio] = useState<number | null>(() => loadedRatios.get(image.url) ?? null);
  const ratio = singleImageRatio(dimRatio, loadedRatio);
  return (
    <div
      className={ratio ? styles.one : `${styles.one} ${styles.single}`}
      style={ratio ? ({ "--ratio": ratio } as CSSProperties) : undefined}
    >
      <Thumb
        item={image}
        proxyWidth={800}
        index={0}
        total={1}
        onOpen={onOpen}
        className={styles.fill}
        contain
        onSize={(w, h) => {
          rememberRatio(image.url, w / h);
          setLoadedRatio(w / h);
        }}
      />
    </div>
  );
}
