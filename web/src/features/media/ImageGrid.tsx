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
 *  - 2〜9 枚: 正方形のグリッド（2 / 4 枚は 2 列、それ以外は 3 列）
 *  - 10 枚以上: 140px 角の横スクロール
 */
export function ImageGrid({ images, onOpen }: { images: MediaItem[]; onOpen: (index: number) => void }) {
  const total = images.length;
  if (total === 0) return null;
  if (total === 1) return <SingleImage image={images[0]} onOpen={onOpen} />;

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

function SingleImage({ image, onOpen }: { image: MediaItem; onOpen: (index: number) => void }) {
  const dimRatio = image.dim && image.dim.w > 0 && image.dim.h > 0 ? image.dim.w / image.dim.h : null;
  const [loadedRatio, setLoadedRatio] = useState<number | null>(null);
  const ratio = dimRatio ?? loadedRatio;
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
        onSize={dimRatio ? undefined : (w, h) => setLoadedRatio(w / h)}
      />
    </div>
  );
}
