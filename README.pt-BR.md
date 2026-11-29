<h1 align="center">bigExtensions</h1>

<p align="center">Fontes de mangá para o <a href="https://mihon.app">Mihon</a> e forks.</p>

<p align="center">
  <a href="https://discord.gg/GZvyZ3zCHV"><img alt="Discord" src="https://img.shields.io/badge/Discord-entre%20no%20servidor-5865F2?logo=discord&logoColor=white"></a>
</p>

<p align="center"><a href="README.md">English</a> · <b>Português</b></p>

## Instalação

Abra **Mais → Configurações → Navegar → Repositórios de extensões** e adicione:

```
https://raw.githubusercontent.com/Lozake001/bigExtensions/repo/index.json
```

O app vai listar todas as fontes. As atualizações chegam pela mesma tela.

Os forks demoram mais para suportar esse formato de repositório, então, se o app
recusar o link, confira se ele está atualizado. O Yokai, por exemplo, só aceita
esse formato a partir da versão 1.10.0.

## Pedidos

Quer uma fonte que não está aqui? [Abra um pedido](https://github.com/Lozake001/bigExtensions/issues/new?template=source_request.yml).

Antes de pedir, veja se o site já não está no [keiyoushi](https://github.com/keiyoushi/extensions), que é um repositório muito maior e o melhor lugar para a maioria das fontes. Este aqui existe para fontes que eu mantenho de perto, então os pedidos são aceitos conforme eu consigo mantê-las funcionando, e não pela popularidade do site.

Uma fonte dificilmente será aceita quando:

- exige conta paga para ler qualquer coisa
- hospeda conteúdo que não pode ser distribuído legalmente
- é espelho de um site que já está na lista

## Como reportar uma fonte quebrada

Os sites mudam com frequência, e uma fonte que funcionava ontem pode quebrar sem aviso. [Reporte aqui](https://github.com/Lozake001/bigExtensions/issues/new?template=broken_source.yml) com a versão da extensão e o que exatamente parou de funcionar, já que navegação, busca e leitura costumam quebrar de forma independente.

## Como contribuir

Pull requests são bem-vindos, seja a correção de uma fonte quebrada ou uma fonte nova.

1. Faça um fork do repositório e crie uma branch a partir da `main`.
2. Faça a alteração e aumente o `versionCode` no `build.gradle.kts` da fonte, senão o app não oferece a atualização.
3. Compile e teste num aparelho antes de abrir o PR.
4. Abra o PR e preencha o checklist.

As fontes ficam em `src/<lang>/<name>` e seguem as mesmas convenções do [keiyoushi/extensions-source](https://github.com/keiyoushi/extensions-source), então o [CONTRIBUTING](https://github.com/keiyoushi/extensions-source/blob/main/CONTRIBUTING.md) de lá vale aqui também, e compensa ler antes de escrever qualquer código.

Se uma fonte quebrou e você sabe o motivo, mas não quer escrever a correção, diga isso na issue. Apontar a requisição que mudou costuma ser a maior parte do trabalho.

## Suporte

As issues são o melhor lugar para qualquer assunto sobre uma fonte, porque ficam pesquisáveis para quem tiver o mesmo problema depois. Para todo o resto, entre no [servidor do Discord](https://discord.gg/GZvyZ3zCHV) ou fale comigo por aqui:

<p align="left">
  <a href="https://discord.com/users/1254123038656430189">
    <img alt="Discord" src="https://img.shields.io/badge/Discord-biglongs-5865F2?style=for-the-badge&logo=discord&logoColor=white">
  </a>
  <a href="https://t.me/donttry999">
    <img alt="Telegram" src="https://img.shields.io/badge/Telegram-%40donttry999-26A5E4?style=for-the-badge&logo=telegram&logoColor=white">
  </a>
</p>

## Créditos

A infraestrutura de build vem do [keiyoushi/extensions-source](https://github.com/keiyoushi/extensions-source), sob a licença Apache 2.0.
