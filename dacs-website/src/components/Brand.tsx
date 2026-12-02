export function Brand({ inverse = false }: { inverse?: boolean }) {
  return <a className={`brand ${inverse ? 'brand-inverse' : ''}`} href="#top" aria-label="DACS — на главную"><img className="brand-logo" src="/assets/dacs-logo.png" alt="" /><span className="brand-word">DACS</span></a>
}
