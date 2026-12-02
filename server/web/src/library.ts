import { createContext } from "preact";
import type { Library } from "./api";

/** The saved areas and lists, for the rule editor's pickers. */
export const LibraryContext = createContext<Library>({ areas: [], lists: [] });

export const listNames = (lib: Library | null): Record<string, string> =>
  Object.fromEntries((lib?.lists ?? []).map((l) => [l.id, l.name]));

/** Comparisons a saved list can be used with. */
export const LIST_CMPS = ["eq", "glob", "contains", "regex"];
