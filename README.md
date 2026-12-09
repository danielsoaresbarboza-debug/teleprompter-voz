# Ponto · teleprompter com voz

App pessoal de teleprompter: o texto acompanha a fala, a palavra "erro" marca o corte, e no fim sai a transcrição, a comparação com o roteiro, a lista de cortes e a legenda (.srt).

- **Site (PWA):** os arquivos da raiz são publicados pelo GitHub Pages (Settings › Pages › main / root).
- **App Android:** `android/` é compilado pelo GitHub Actions a cada mudança e fica em Releases › `Ponto.apk`. O APK abre o site, então telas e funções se atualizam sozinhas.
- `version.json` = versão do site · `apk.json` = versão do APK (o workflow atualiza sozinho).
