/**
 * Generates a random temporary password meeting complexity criteria.
 * 14 characters: the backend password policy requires at least 12
 * (Phase 3.23), and these temporary passwords are set through it.
 * Pure utility with no demo data or client-side hashing dependencies.
 * @returns {string}
 */
export function generateTempPassword() {
  const upper = 'ABCDEFGHJKLMNPQRSTUVWXYZ';
  const lower = 'abcdefghijkmnopqrstuvwxyz';
  const nums = '23456789';
  const spec = '@#$!';

  const getRandom = (str) => {
    if (typeof window !== 'undefined' && window.crypto?.getRandomValues) {
      const buf = new Uint32Array(1);
      window.crypto.getRandomValues(buf);
      return str.charAt(buf[0] % str.length);
    }
    return str.charAt(Math.floor(Math.random() * str.length));
  };

  return `${getRandom(upper)}${getRandom(lower)}${getRandom(lower)}${getRandom(nums)}${getRandom(nums)}${getRandom(spec)}${getRandom(upper)}${getRandom(lower)}${getRandom(nums)}${getRandom(spec)}${getRandom(lower)}${getRandom(upper)}${getRandom(nums)}${getRandom(lower)}`;
}
