const DAY = 86400000;

const dateParts = (at, timeZone = "Asia/Tehran") =>
  Object.fromEntries(
    new Intl.DateTimeFormat("en-US", {
      timeZone,
      year: "numeric",
      month: "2-digit",
      day: "2-digit",
      hour: "2-digit",
      minute: "2-digit",
      second: "2-digit",
      hourCycle: "h23",
    })
      .formatToParts(at)
      .filter((x) => x.type !== "literal")
      .map((x) => [x.type, Number(x.value)]),
  );
export function officeDay(at = Date.now()) {
  const p = dateParts(at);
  return Math.floor(Date.UTC(p.year, p.month - 1, p.day) / DAY);
}
export function officeTime(day, minute) {
  const target = day * DAY + minute * 60000;
  let value = target;
  for (let i = 0; i < 3; i++) {
    const p = dateParts(value);
    const rendered = Date.UTC(
      p.year,
      p.month - 1,
      p.day,
      p.hour,
      p.minute,
      p.second,
    );
    value += target - rendered;
  }
  return value;
}
