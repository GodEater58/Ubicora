package com.officinastock.app

import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 4.31 audit: database rules that used to lose stock or data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class Audit431DbTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db:StockDb
    private lateinit var ops:OperationsDb
    private var profile=0L;private var source=0L;private var destination=0L;private var item=0L
    private fun message(block:()->Unit):String = try { block(); fail("Operazione accettata"); "" } catch(e:IllegalArgumentException) { e.message ?: "" }
    @Before fun prepare(){
        context.deleteDatabase("officina_stock_native4.db")
        db=StockDb(context)
        ops=OperationsDb(db)
        profile=db.createProfile("Gestore","1234")
        source=db.createWarehouse(profile,"Origine","")
        destination=db.createWarehouse(profile,"Destinazione","")
        item=db.addItem(source,"Cuscinetto","Ricambi",20.0,5.0,"pz","")
    }
    @After fun clean(){db.close()}

    @Test fun siteWithShippedTransferIsNotDeleted(){
        val t=ops.requestTransfer(source,destination,item,4.0,"Manager")
        ops.progressTransfer(t,"Manager","SHIP")
        assertTrue(message { db.deleteWarehouse(profile,destination) }.contains("in viaggio"))
        assertTrue(message { db.deleteWarehouse(profile,source) }.contains("in viaggio"))
        ops.progressTransfer(t,"Manager","RECEIVE")
        db.deleteWarehouse(profile,destination)
        assertEquals(16.0,db.item(item)!!.quantity,0.0)
    }

    @Test fun receivingWithoutCreatingRefusesAMissingArticle(){
        val t=ops.requestTransfer(source,destination,item,4.0,"Manager")
        ops.progressTransfer(t,"Manager","SHIP")
        message { ops.progressTransfer(t,"Manager","RECEIVE",createMissing=false) }
        assertTrue(db.items(destination).isEmpty())
        ops.progressTransfer(t,"Manager","RECEIVE")
        assertEquals(4.0,db.items(destination).single().quantity,0.0)
    }

    @Test fun siteTransferRefusesSameCodeWithAnotherUnit(){
        val there=db.transferToSite(item,destination,2.0,createMissing=true)
        db.movement(there,-2.0,"Prelievo")
        db.updateItemDetails(destination,there,"Cuscinetto","Ricambi",0.0,"kg","",null,"",null)
        assertTrue(message { db.transferToSite(item,destination,1.0,createMissing=true) }.contains("unità"))
        assertEquals(18.0,db.item(item)!!.quantity,0.0)
    }

    @Test fun undoneMovementsAreNotConsumption(){
        db.movement(item,-3.0,"Prelievo")
        db.movement(item,3.0,"Annullato: Prelievo 3 pz · Cuscinetto",system=true)
        db.movement(item,5.0,"Carico")
        db.movement(item,-5.0,"Annullato: Carico 5 pz · Cuscinetto",system=true)
        db.movement(item,-2.0,"Prelievo")
        val usage=db.usageSummary(source,System.currentTimeMillis()+1000).single { it.itemId==item }
        assertEquals(2.0,usage.consumed7,0.0)
        assertEquals(2.0,usage.consumed90,0.0)
    }

    @Test fun duplicateCodeIsAClearMessage(){
        val other=db.addItem(source,"Vite","Ricambi",1.0,0.0,"pz","")
        val taken=db.item(item)!!.sku
        assertTrue(message { db.updateItemDetails(source,other,"Vite","Ricambi",0.0,"pz","",null,"",null,sku=taken) }.contains("già di un altro articolo"))
    }

    @Test fun demoWithOpenWorkIsKept(){
        db.seedDemo(source)
        val demo=db.items(source).first { it.note.startsWith("[DEMO]") }
        val order=ops.createOrder(source,demo.id,1.0,"Fornitore","Manager")
        assertTrue(message { db.removeDemo(source) }.contains("lavori aperti"))
        assertNotNull(db.item(demo.id))
        ops.advanceOrder(source,order,"CANCEL","Manager")
        db.removeDemo(source)
        assertNull(db.item(demo.id))
        assertNotNull(db.item(item))
    }
}
