/* The highest revision this device has met. Kept between runs, or a server
   could show an old state unnoticed (V-2.2). */
export type SeenRevision = {
  readonly get: () => Promise<number>;
  readonly raise: (revision: number) => Promise<void>;
};

export const createSeenRevision = (initial = 0): SeenRevision => {
  let highest = initial;
  return {
    get: async () => highest,
    raise: async (revision) => {
      highest = Math.max(highest, revision);
    },
  };
};
