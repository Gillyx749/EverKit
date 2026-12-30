// Shared by the server and the pages.
/** The first date in a series that is later than `after`. Counting from the anchor keeps the 31st on the 31st. */
export function nextDate(anchor, repeat, after) {
  const [y, m, d] = anchor.split('-').map(Number);
  const at = n => {
    if (repeat === 'daily' || repeat === 'weekly') return new Date(Date.UTC(y, m - 1, d + n * (repeat === 'weekly' ? 7 : 1))).toISOString().slice(0, 10);
    const months = m - 1 + n * (repeat === 'yearly' ? 12 : 1);
    const last = new Date(Date.UTC(y, months + 1, 0)).getUTCDate();
    return new Date(Date.UTC(y, months, Math.min(d, last))).toISOString().slice(0, 10);
  };
  const days = (Date.parse(after) - Date.parse(anchor)) / 864e5;
  const per = { daily: 1, weekly: 7, monthly: 31, yearly: 366 }[repeat];
  let n = Math.max(0, Math.floor(days / per) - 1);
  while (at(n) <= after) n++;
  return at(n);
}
