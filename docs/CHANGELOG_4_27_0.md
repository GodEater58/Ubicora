# Ubicora 4.27.0: revisione con lo swarm di agenti e mappa animata

Correzioni e novità della revisione completa ([GodEater58/Ubicora#75](https://github.com/GodEater58/Ubicora/pull/75)).

## Sicurezza

| Prima | Ora |
|---|---|
| Un satellite limitato a un reparto poteva ricollegarsi con un'altra lettera e avere tutto il magazzino | I permessi seguono il telefono anche se cambia lettera |
| Un reso fuori reparto («Annullato», «Restituito») poteva caricare qualsiasi quantità | Il reso non supera quanto quel telefono ha prelevato |
| Riportando la data indietro l'impronta evitava il PIN dei 7 giorni | Contano anche l'ora più recente vista dal telefono e l'orologio interno |

## Correzioni

| Prima | Ora |
|---|---|
| Un trasferimento rifiutato che non riusciva a rimettere la merce la faceva sparire senza avviso | Compare tra i conflitti |
| I consumi contavano trasferimenti tra sedi e prestiti fatti dai satelliti | Contano solo i prelievi veri |
| La fotocamera dell'articolo restava agganciata se il riquadro si chiudeva subito | Viene rilasciata |
| In tema chiaro i colori della mappa perdevano contrasto; le misure si sovrapponevano zoomando | Colori fissi per la tela scura; misure separate |

## Mappa animata

- La mappa scorre fino allo scaffale invece di saltare; un tocco la ferma.
- Lo scaffale trovato emette due anelli ambra per 5 secondi.
- Durante la ricerca gli altri scaffali sfumano e tornano alla chiusura.
- Con le animazioni di sistema disattivate tutto resta statico.

## Prestazioni

- Miniature delle foto in cache; la ricerca negli articoli filtra dopo una breve pausa di digitazione.
