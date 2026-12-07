import { act, renderHook } from "@testing-library/react";
import { generateSecretKey, getPublicKey } from "nostr-tools/pure";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { DEFAULT_COLUMNS } from "../../lib/columns";
import {
  applyOwnRelayList,
  loadRelayTable,
  pool,
  setRelayReadWrite,
  unloadRelayTable,
  useReadRelays,
} from "../../nostr/pool";
import { useSession } from "../../signer/session";
import { ScriptedWebSocket } from "../../test/scriptedWebSocket";
import { useColumnFeed } from "./useColumnFeed";

// [#1114] リレー表を書き直しても、読むリレーの中身が同じならカラムの REQ を張り直さない。
// プールは本物（WebSocket だけ偽物）で、実際に送った REQ / CLOSE を見る

const HASHTAG = DEFAULT_COLUMNS[1];
const A = "wss://deck-relays-a.example/";
const B = "wss://deck-relays-b.example/";

let me: string;

beforeEach(() => {
  vi.stubGlobal("WebSocket", ScriptedWebSocket);
  localStorage.clear();
  me = getPublicKey(generateSecretKey());
  useSession.setState({ status: "in", method: "nip07", pubkey: me });
  loadRelayTable(me);
  applyOwnRelayList(
    me,
    [
      { url: A, read: true, write: true },
      { url: B, read: true, write: false },
    ],
    1_000,
  );
});

afterEach(() => {
  unloadRelayTable();
  pool.close();
  localStorage.clear();
  vi.unstubAllGlobals();
});

function socketOf(url: string): ScriptedWebSocket {
  const socket = ScriptedWebSocket.latest(url);
  if (!socket) throw new Error(`no socket for ${url}`);
  return socket;
}

it("Write だけの切り替え・同じ内容の kind:10002 では張り直さず、読むリレーが変わったときだけ張り直す", () => {
  const { result, unmount } = renderHook(() => ({ feed: useColumnFeed(HASHTAG), relays: useReadRelays() }));
  const relays = result.current.relays;
  expect(relays).toEqual([A, B]);
  for (const url of [A, B]) act(() => socketOf(url).accept());
  expect(socketOf(A).reqs()).toHaveLength(1);
  expect(socketOf(B).reqs()).toHaveLength(1);
  const sentA = socketOf(A).sent.length;
  const sentB = socketOf(B).sent.length;

  // Write だけ切り替えた（読むリレーは同じ）
  act(() => setRelayReadWrite(B, true, true));
  // 同じ内容の kind:10002 がもう一度届いた
  act(() =>
    applyOwnRelayList(
      me,
      [
        { url: A, read: true, write: true },
        { url: B, read: true, write: true },
      ],
      1_000,
    ),
  );
  expect(result.current.relays).toBe(relays);
  // CLOSE も REQ も送っていない
  expect(socketOf(A).sent).toHaveLength(sentA);
  expect(socketOf(B).sent).toHaveLength(sentB);

  // 読むリレーから外した: 中身が変わったので張り直す（外れたリレーは CLOSE）
  act(() => setRelayReadWrite(B, false, true));
  expect(result.current.relays).toEqual([A]);
  expect(socketOf(B).sent.at(-1)?.[0]).toBe("CLOSE");
  expect(socketOf(A).reqs()).toHaveLength(2);
  unmount();
});
