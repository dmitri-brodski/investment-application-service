export function deskDateFormat(locales?: string | string[], timeZone?: string): Intl.DateTimeFormat {
  return new Intl.DateTimeFormat(locales, {
    day: 'numeric', month: 'short', year: 'numeric',
    hour: 'numeric', minute: '2-digit', timeZoneName: 'short', timeZone,
  });
}

export function deskAmountFormat(locales?: string | string[]): (amount: string, currency: string) => string {
  const format = new Intl.NumberFormat(locales, { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  const digits = new Intl.NumberFormat(locales, { useGrouping: false });
  return (amount, currency) => {
    const [whole, fraction = ''] = amount.split('.');
    // Group the integer as BigInt and substitute the original decimal digits.
    const localizedFraction = [...fraction.padEnd(2, '0')].map((digit) => digits.format(Number(digit))).join('');
    const value = format.formatToParts(BigInt(whole))
      .map((part) => part.type === 'fraction' ? localizedFraction : part.value).join('');
    return value + ' ' + currency;
  };
}
