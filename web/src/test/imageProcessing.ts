import { vi } from "vitest";

/**
 * 画像を読めて再エンコードできるブラウザを装う（jsdom には createImageBitmap と canvas の描画が無い）。
 * [#1106] 再エンコードできない画像は添付できない（元のファイルを上げない）ので、画像の添付・アップロードを
 * 通すテストは beforeEach でこれを入れ、afterEach で restore() を呼ぶ。
 * 書き出す Blob の中身は "encoded"（7 バイト）、MIME は頼まれた形式（WebP）。
 */
export function stubImageProcessing(size: { width: number; height: number } = { width: 800, height: 600 }): {
  restore(): void;
} {
  const had = "createImageBitmap" in globalThis;
  const previous = globalThis.createImageBitmap;
  globalThis.createImageBitmap = (async () => ({
    ...size,
    close: () => {},
  })) as unknown as typeof createImageBitmap;
  const getContext = vi.spyOn(HTMLCanvasElement.prototype, "getContext").mockImplementation((() => ({
    imageSmoothingQuality: "low",
    setTransform: () => {},
    drawImage: () => {},
    getImageData: (_x: number, _y: number, w: number, h: number) => ({
      data: new Uint8ClampedArray(w * h * 4).fill(128),
    }),
  })) as unknown as typeof HTMLCanvasElement.prototype.getContext);
  const toBlob = vi
    .spyOn(HTMLCanvasElement.prototype, "toBlob")
    .mockImplementation((callback, type) => callback(new Blob(["encoded"], { type: type ?? "image/png" })));
  return {
    restore() {
      getContext.mockRestore();
      toBlob.mockRestore();
      if (had) globalThis.createImageBitmap = previous;
      else Reflect.deleteProperty(globalThis, "createImageBitmap");
    },
  };
}
