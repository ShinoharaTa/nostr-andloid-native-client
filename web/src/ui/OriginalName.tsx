import styles from "./OriginalName.module.css";

/**
 * [#1041] ニックネームを付けている相手の、元の名前（薄く・小さく）。名前の要素の中に、ニックネームの後ろへ置く。
 * 名前の要素が 1 行で省略（ellipsis）する作りなら、幅が足りないときは後ろにあるこちらから先に省かれる。
 * name が null（ニックネームを付けていない）なら何も出さない。
 */
export function OriginalName({ name }: { name: string | null | undefined }) {
  if (!name) return null;
  return <span className={styles.original}>{name}</span>;
}
