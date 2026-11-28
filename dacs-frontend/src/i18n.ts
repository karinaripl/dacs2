import english from './en.json'
export function locale() { return document.documentElement.lang === 'en' ? 'en-US' : 'ru-RU' }
export function t(text: string): string {
  if (document.documentElement.lang !== 'en') return text
  const key = text.trim().replace(/\s+/g, ' ')
  const translated = (english as Record<string, string>)[key]
  if (!translated) return text
  return text.replace(key === text.trim() ? text.trim() : /\S[\s\S]*\S|\S/, translated)
}

export function duration(years: number | null, days: number | null) {
  const count = years ?? days ?? 0
  if (locale() === 'en-US') return `${count} ${years != null ? count === 1 ? 'year' : 'years' : count === 1 ? 'day' : 'days'}`
  const form = (one: string, few: string, many: string) => count % 100 >= 11 && count % 100 <= 14 ? many : count % 10 === 1 ? one : count % 10 >= 2 && count % 10 <= 4 ? few : many
  return `${count} ${years != null ? form('год', 'года', 'лет') : form('день', 'дня', 'дней')}`
}
