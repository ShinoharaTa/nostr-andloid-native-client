import { encode } from "blurhash";
import { editTransform, type ImageEdit, isEdited, NO_EDIT } from "./imageEdit";
import type { UploadFile } from "./nip96";

/**
 * 画像の圧縮（ネイティブ ImageCompressionPrefs の「中」の既定値。ComposeSheet の解像度の既定も「中」）。
 * 長辺をこの px 以下へ縮めて再エンコードする。
 */
export const IMAGE_MAX_DIM = 1200;
/** 再エンコードの品質（%。ネイティブ ImageCompressionPrefs.DEFAULT_QUALITY） */
export const IMAGE_QUALITY = 85;
/** blurhash を計算する縮小画像の長辺（px） */
const BLURHASH_DIM = 32;

export type MediaKind = "image" | "video";

/** アップロードする中身と、imeta に入れる手元で分かる値 */
export type ProcessedMedia = UploadFile & { dim?: { w: number; h: number }; blurhash?: string };

/** 添付できるファイルの種類（画像・動画以外は null） */
export function mediaKindOfFile(file: File): MediaKind | null {
  if (file.type.startsWith("image/")) return "image";
  if (file.type.startsWith("video/")) return "video";
  return null;
}

/** 拡張子を付け替える（ネイティブ: `name.substringBeforeLast('.', name) + ".webp"`） */
function renameTo(name: string, ext: string): string {
  const dot = name.lastIndexOf(".");
  return `${dot < 0 ? name : name.slice(0, dot)}.${ext}`;
}

/** アニメーション WebP か（RIFF / WEBP / VP8X のフラグの Animation ビット） */
async function isAnimatedWebp(file: Blob): Promise<boolean> {
  const head = new Uint8Array(await file.slice(0, 21).arrayBuffer());
  if (head.length < 21) return false;
  const ascii = (from: number, to: number) => String.fromCharCode(...head.subarray(from, to));
  return (
    ascii(0, 4) === "RIFF" && ascii(8, 12) === "WEBP" && ascii(12, 16) === "VP8X" && (head[20] & 0x02) !== 0
  );
}

/** 圧縮しない画像（GIF・アニメーション WebP。再エンコードで動きが消える） */
export async function keepOriginal(file: File): Promise<boolean> {
  if (file.type === "image/gif") return true;
  if (file.type === "image/webp") return isAnimatedWebp(file);
  return false;
}

function canvasOf(w: number, h: number): HTMLCanvasElement {
  const canvas = document.createElement("canvas");
  canvas.width = w;
  canvas.height = h;
  return canvas;
}

function toBlob(canvas: HTMLCanvasElement, type: string, quality: number): Promise<Blob | null> {
  return new Promise((resolve) => canvas.toBlob(resolve, type, quality));
}

/** WebP で書き出す（ネイティブ Android と同じ）。WebP を書けないブラウザは JPEG（ネイティブ iOS と同じ） */
async function encodeCanvas(canvas: HTMLCanvasElement, quality: number): Promise<Blob | null> {
  const webp = await toBlob(canvas, "image/webp", quality);
  if (webp?.type === "image/webp") return webp;
  const jpeg = await toBlob(canvas, "image/jpeg", quality);
  return jpeg?.type === "image/jpeg" ? jpeg : null;
}

/** 縮小した画像から blurhash を計算する（縦長は 3×4、横長は 4×3 の成分）。失敗は undefined */
function blurhashOf(bitmap: ImageBitmap, edit: ImageEdit): string | undefined {
  try {
    const scale = Math.min(1, BLURHASH_DIM / Math.max(bitmap.width, bitmap.height));
    const dw = Math.max(1, Math.round(bitmap.width * scale));
    const dh = Math.max(1, Math.round(bitmap.height * scale));
    const { width: w, height: h, matrix } = editTransform(dw, dh, edit);
    const ctx = canvasOf(w, h).getContext("2d");
    if (!ctx) return undefined;
    ctx.setTransform(...matrix);
    ctx.drawImage(bitmap, -dw / 2, -dh / 2, dw, dh);
    const { data } = ctx.getImageData(0, 0, w, h);
    return w >= h ? encode(data, w, h, 4, 3) : encode(data, w, h, 3, 4);
  } catch {
    return undefined;
  }
}

/**
 * 画像を長辺 maxDim px 以下へ縮めて品質 quality% で再エンコードする（ネイティブ processImage）。
 * maxDim が null（解像度「高」）でも縮小しないだけで、再エンコードして EXIF（位置情報等）は必ず取り除く
 * （プラポリ 4.4「画像は送信前に端末内で縮小・再圧縮し、EXIF を取り除く」。ネイティブ Android の HIGH は
 * 無加工で元バイトを返すが、Web はここを優先してこの関数では常に再エンコードする）。
 * EXIF の向きは画素へ焼き込む（createImageBitmap の imageOrientation: "from-image"。再エンコードで EXIF は消える）。
 * GIF・アニメーション WebP は圧縮しない（再エンコードで動きが消えるため。元のファイルをそのまま返す）。
 * [#1106] 再エンコードできなかった画像（ブラウザが読めない HEIC 等・canvas が使えない・書き出しの失敗・例外）は
 * null を返す。元のファイルは返さない（EXIF の位置情報が付いたまま上がるため）。呼び出し側は添付を外して知らせる。
 * GIF・アニメーション WebP だけは、読めなくても今までどおり元のまま返す（寸法・blurhash は読めたときだけ付く）。
 * edit（回転・左右反転）は EXIF の向きを直した後に重ねて画素へ焼き込む。寸法・blurhash も編集後のもの。
 * GIF・アニメーション WebP は編集も効かない（元のまま）。
 * 寸法・blurhash は読めた画像なら付ける（imeta 用。maxDim が null でも付ける）。
 */
export async function processImage(
  file: File,
  maxDim: number | null = IMAGE_MAX_DIM,
  quality = IMAGE_QUALITY,
  edit: ImageEdit = NO_EDIT,
): Promise<ProcessedMedia | null> {
  const original: ProcessedMedia = {
    blob: file,
    mime: file.type || "image/jpeg",
    name: file.name || "image",
  };
  // 加工しない形式かを先に決める（読めなかったときに、元のまま返してよいのはこの形式だけ）
  let keep: boolean;
  try {
    keep = await keepOriginal(file);
  } catch {
    return null;
  }
  let bitmap: ImageBitmap;
  try {
    bitmap = await createImageBitmap(file, { imageOrientation: "from-image" });
  } catch {
    return keep ? original : null;
  }
  try {
    const dim = { w: bitmap.width, h: bitmap.height };
    if (keep) return { ...original, dim, blurhash: blurhashOf(bitmap, NO_EDIT) };
    if (dim.w <= 0 || dim.h <= 0) return null;
    const applied = isEdited(edit) ? edit : NO_EDIT;
    const blurhash = blurhashOf(bitmap, applied);

    const scale = maxDim === null ? 1 : Math.min(1, maxDim / Math.max(dim.w, dim.h));
    const dw = Math.max(1, Math.round(dim.w * scale));
    const dh = Math.max(1, Math.round(dim.h * scale));
    const { width: w, height: h, matrix } = editTransform(dw, dh, applied);
    const canvas = canvasOf(w, h);
    const ctx = canvas.getContext("2d");
    if (!ctx) return null;
    ctx.imageSmoothingQuality = "high";
    ctx.setTransform(...matrix);
    ctx.drawImage(bitmap, -dw / 2, -dh / 2, dw, dh);
    const encoded = await encodeCanvas(canvas, quality / 100);
    if (!encoded) return null;
    const ext = encoded.type === "image/webp" ? "webp" : "jpg";
    return { blob: encoded, mime: encoded.type, name: renameTo(original.name, ext), dim: { w, h }, blurhash };
  } catch {
    return null;
  } finally {
    bitmap.close();
  }
}

/** 動画は圧縮しない（原バイトのまま。ネイティブの解像度「高」= 無変換と同じ） */
export function processVideo(file: File): ProcessedMedia {
  return { blob: file, mime: file.type || "video/mp4", name: file.name || "video" };
}
