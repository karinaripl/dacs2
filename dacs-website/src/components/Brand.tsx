export function Brand({ inverse = false }: { inverse?: boolean }) {
  return <a className={`brand ${inverse ? 'brand-inverse' : ''}`} href="#top" aria-label="DACS — на главную"><span className="brand-mark" aria-hidden="true"><span /></span><span className="brand-word">DACS<span className="brand-dot">.</span></span></a>
}
