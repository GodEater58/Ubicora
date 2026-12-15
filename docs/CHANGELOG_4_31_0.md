# Ubicora 4.31.0 — correzioni dall'audit completo

## Sicurezza e accesso
| Prima | Ora |
|---|---|
| Con un selettore file, la fotocamera o l'AR aperti, premendo Home l'app restava sbloccata | Si blocca se resti fuori più di 2 minuti (15 per la scansione AR) o se non torni dall'altra app |
| La regola del PIN ogni 7 giorni si aggirava riavviando e spostando la data indietro | Conta anche il tempo di accensione: non si aggira. Dopo l'aggiornamento il PIN viene chiesto una volta |
| Il rapporto di un crash si leggeva prima del PIN e conteneva testi dei dati | Solo nomi delle eccezioni e righe del codice, mostrato dopo l'accesso |
| Il backup conteneva i dati per ricavare i PIN | Il PIN non è più nel backup: dopo un ripristino si sceglie un PIN nuovo al primo accesso |
| Un tag NFC estraneo poteva proporre l'ingresso in un'altra squadra | Gli inviti alla squadra si leggono solo con la fotocamera |

## Permessi e dati
| Prima | Ora |
|---|---|
| Un satellite «solo prelievo» o di un altro reparto poteva spostare giacenza in un'altra sede, ricevere merce, approvare inventari | Stesse regole dei carichi e delle rettifiche |
| Eliminando una sede con un trasferimento in viaggio i pezzi sparivano | Eliminazione rifiutata finché ci sono trasferimenti in viaggio |
| Dopo il blocco, la scansione successiva poteva confermare un prelievo non chiesto | La conferma in attesa si annulla col blocco |
| «Rimuovi demo» cancellava anche ordini, prenotazioni e trasferimenti aperti | Rifiutato, con i nomi degli articoli demo ancora in uso |
| Gli annulli gonfiavano consumi e proposte di riordino | Un annullo compensa il movimento originale |
| Trasferimento tra sedi con stesso codice e unità diversa: quantità sommate | Rifiutato |
| Ricevendo un trasferimento un satellite creava l'articolo (doppioni offline) | Come per lo spostamento diretto: l'articolo deve esistere nella sede di arrivo |
| Modifica scheda e operazione dalla squadra nello stesso momento | Controlli e modifica in un'unica transazione; codice doppio con messaggio chiaro |
| Lista di prelievo con sole righe fatte che non si chiudeva | Si chiude |

## Sincronizzazione
| Prima | Ora |
|---|---|
| Un telefono poteva spacciarsi per un altro satellite | Ogni satellite ha una chiave sua, mai condivisa; il centrale la riconosce. Pulsante «riconoscilo di nuovo» per un telefono reinstallato |
| Ripristinando un vecchio backup sul centrale si perdevano movimenti dei satelliti | I satelliti tengono i movimenti confermati per 30 giorni e li rimandano |
| Un file con un evento illeggibile bloccava il satellite per sempre | L'evento diventa un conflitto, il resto passa |
| Con l'orologio del centrale indietro i satelliti rifiutavano i suoi file | Il centrale numera i suoi file: l'orologio non conta più |
| Un file vecchio rimetteva prestiti e foto richieste al valore vecchio | Ignorato per quelle parti |
| «Cancella elenco» dei conflitti sbloccava anche le cancellazioni sospese dopo un ripristino | Si cancellano solo i conflitti mostrati |

## Interfaccia
| Prima | Ora |
|---|---|
| A un telefono «solo prelievo» comparivano Carica, Rettifica, Sposta | Nascosti |
| Con una sincronizzazione in corso la quantità digitata si perdeva | Il pulsante attende e il dialogo resta aperto |
| «Oggi» non cambiava dopo mezzanotte | Si aggiorna |
| «Salta» nel prelievo guidato a volte non faceva nulla | Attivo solo quando cambia qualcosa |
| Nella raffica non si prelevava l'ultimo mezzo pezzo (es. 2,5) | Si arriva alla quantità disponibile |
| Dialoghi di lotti e ordini con limiti vecchi dopo una sincronizzazione | Leggono sempre il dato attuale |

## Mappa
| Prima | Ora |
|---|---|
| Un corridoio o una porta creati dopo «rubavano» il tocco allo scaffale | Vince la struttura toccata davvero, poi quella in rilievo |
| Un tocco fuori dalla pianta selezionava una struttura sul bordo | Fuori pianta non si seleziona nulla |
| «Circa N m» anche con percorso solo indicativo | «Percorso indicativo: nessun passaggio libero trovato» |
| AR: la richiesta del permesso fotocamera si ripeteva all'infinito | Chiesta una volta; se rifiutata, l'AR si chiude con un messaggio |
| Nelle piante grandi il percorso non passava da varchi stretti | Passa, senza attraversare i muri |
| Nome di struttura con 19 o più cifre finali: crash su «Crea in fila» | Nessun crash |
| Duplicata accanto a una parete, la copia finiva sopra l'originale | Cerca un posto libero o avvisa |
| Spostamenti nulli e «Annulla» persi nella cronologia | Non più |

## Server e PC
| Prima | Ora |
|---|---|
| Una chiave di accesso ritirata restava valida fino al riavvio del server | Scade con l'elenco delle chiavi (1 ora) |
| Token inventati facevano riscaricare le chiavi di continuo | Al massimo una volta ogni 30 secondi |
| Il client aziendale ritentava all'infinito gli errori definitivi | Distingue errori definitivi e temporanei, indica l'evento rifiutato |
| PC: codici uguali a parte maiuscole/minuscole bloccavano l'apertura | Distinti come sul telefono |
| PC: un file costruito ad arte poteva bloccare il browser | Limite dopo la decompressione |
| PC: «0x10» letto come 16 | Solo numeri decimali |

Lasciato fuori di proposito: offuscamento dell'APK (R8), da attivare con un collaudo dedicato.
