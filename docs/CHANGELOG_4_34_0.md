# Ubicora 4.34.0

Correzioni della caccia ai bug sulla 4.33.0 (app Android, pagina Web e server).

| Prima | Ora |
|---|---|
| Un prelievo fatto su un satellite poteva essere rifiutato dal centrale (prenotazioni, lotti o seriali, ultimi pezzi presi da due telefoni offline): la giacenza risaliva in silenzio | Il prelievo è già avvenuto, quindi il centrale lo registra sempre. Se scende sotto le prenotazioni, sotto i lotti o sotto zero (portata a 0), il centrale riceve un avviso da controllare |
| Il satellite non sapeva nulla delle sue modifiche rifiutate dal centrale | Con l'aggiornamento successivo il satellite vede tra i conflitti «Il centrale non l'ha applicato: …», una volta sola |
| Un telefono appena collegato poteva fare tutto (creare, caricare, spostare, chiedere modifiche alle schede) | Parte con «Solo prelievo» finché il centrale non gli dà un ruolo. I telefoni già collegati prima della 4.34 restano manutentori di tutte le categorie, come prima |
| Un codice cambiato a mano poteva contenere spazi, accenti o minuscole: etichetta QR e tag NFC illeggibili | Il codice si salva in maiuscolo e solo con lettere, cifre e . _ / - (quello che lo scanner legge) |
| «abc-1» e «ABC-1» potevano convivere: la scansione apriva il primo, anche nel prelievo a raffica e guidato | Due codici uguali a parte le maiuscole non si possono più creare (Android e Web). Se esistono già, la scansione non apre nessuno dei due invece di quello sbagliato |
| Spazio condiviso Web bloccato da due codici in maiuscole diverse | Il Web rifiuta il secondo codice già quando lo crei o lo importi |
| Web: ordini ricevuti a rate con decimali che restavano «Ordinato» per un residuo invisibile | L'ordine si chiude quando il residuo è sotto un decimillesimo; la finestra propone il residuo arrotondato |
| Gestione › Trasferimenti su un satellite: non arrivavano al centrale e potevano restare in viaggio per sempre | Su un satellite, tra le sedi della squadra si usa «Sposta in un'altra sede», l'unico che il centrale vede. Un trasferimento già aperto si può sempre annullare |
| Un prelievo con nota «Trasferito a linea 3» non contava come consumo | Una nota scritta a mano che inizia come le note dell'app diventa «Nota: …»: il prelievo conta come consumo |
| CSV di Android con «1.0E7» o «1.0E-4», rifiutato dal Web | Numeri sempre scritti per intero (10000000, 0.0001) |
| Inventario sotto la quantità prenotata rifiutato | Il conteggio è quello che c'è a scaffale: si registra sempre |
| Un conteggio aperto veniva annullato da qualsiasi movimento o scambio della squadra | All'approvazione vale il conteggio più quello che si è mosso dopo |
| I satelliti contavano gli «Allineamento dal centrale» come consumo | Non sono più consumi |
| Eliminare un articolo cancellava in silenzio prenotazioni, lotti e seriali | Prima vanno chiuse le prenotazioni e scaricati lotti e seriali |
| Prelievo guidato con meno pezzi del richiesto: la parte mancante spariva | Restano in fondo alla lista, con il messaggio «ne mancano …» |
| Ubicora si apriva con qualsiasi tag NFC di testo | Solo con i tag di Ubicora. I tag scritti prima della 4.34 si leggono ancora ad app aperta; per farli aprire anche ad app chiusa, riscrivili dalla scheda |
| Server: prezzi e budget visibili a magazzino e manutenzione | Solo direzione (MANAGER) e acquisti (PURCHASING) li vedono |
| Un satellite che cambiava lettera non poteva più rendere quello che aveva prelevato fuori reparto | Conta anche quello prelevato con le lettere precedenti |
| Un satellite ricordava le modifiche già confermate per 30 giorni: un centrale tornato a un backup più vecchio le perdeva | Le ricorda 400 giorni e, se il backup è ancora più vecchio, lo dice tra i conflitti |

Dopo l'aggiornamento: aggiorna prima il telefono centrale. Un satellite aggiornato prima del centrale resta in «Solo prelievo» finché il centrale non è aggiornato anche lui.
