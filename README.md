# Sessão TV

App pessoal para assistir pelos addons do Stremio na TV (TCL P8K), com interface no estilo Netflix.

## Como o projeto está organizado

| Pasta / arquivo | O que é |
|---|---|
| `index.html` | A interface inteira. A TV baixa este arquivo daqui do GitHub e se atualiza sozinha. |
| `android/` | O app que vai instalado na TV (APK): player ExoPlayer, conferência do áudio PT-BR, atualização automática e proteção contra versão com defeito. |
| `tests/` | Testes automáticos da interface e o verificador de código morto. |

## Como as atualizações chegam na TV

- **Interface (`index.html`)**: o Claude publica aqui no GitHub pelo navegador. O app da TV confere o GitHub quando abre (e a cada 10 minutos) e se atualiza sozinho, sem instalar nada.
- **App Android (APK)**: muda raramente. Precisa instalar na TV com o `instalar-na-tv.bat` da pasta `Sessao TV` (ou pela ponte `ponte-tv.bat`).

## Antes de publicar: rodar os testes

```
cd tests
npm install
npx playwright install chromium
npm test
```

Todos precisam passar. O teste "sem código morto" falha se sobrar função que ninguém usa, ou método do app Android que a interface não chama mais. Quando isso acontecer, apague o que sobrou em vez de deixar para depois.

## Gerar o APK

Precisa de Linux (ou WSL) com Java 17+, `aapt`, `zipalign` e `apksigner`
(Ubuntu: `sudo apt install aapt zipalign apksigner`).

```
cd android
sh tools/baixar-ferramentas.sh
sh tools/extrair-do-apk.sh "D:/Sessao TV/sessao-tv.apk"
mkdir -p keystore && cp "D:/Sessao TV/Guardar/sessao-tv-chave-assinatura.keystore" keystore/sessao.keystore
VC=19 VN=1.5.0 sh build.sh
```

O APK sai em `android/build/sessao-tv.apk`. A cada versão nova, aumente `VC` (número inteiro) e `VN`.

**A chave de assinatura nunca vai para o GitHub** (o repositório é público). Ela fica só na pasta `Guardar`. Sem ela a TV não aceita atualizar o app, então guarde uma cópia em outro lugar também.

## Proteção contra atualização com defeito (app 1.5.0 em diante)

Quando a interface abre, ela avisa o app (`SessaoNative.bootOk`). Se uma versão nova não avisar em 45 segundos, o app volta sozinho para a última versão que funcionou, mostra um aviso e não baixa mais aquela versão. A próxima versão publicada (número maior) é baixada normalmente.

## Histórico do código Android

O código original se perdeu na formatação do PC em novembro de 2026. A versão 1.4.1 foi reconstruída a partir do APK instalado na TV e conferida classe por classe: o bytecode é idêntico ao original. As bibliotecas (Media3 1.4.1 e Guava), o ícone e o logo não ficam no GitHub: o `extrair-do-apk.sh` tira essas partes do próprio APK.
