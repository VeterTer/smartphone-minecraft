package dev.minephone;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import dev.minephone.DisplayMapping.Quad;
import dev.minephone.DisplayMapping.Vertex;

class DisplayMappingTest {
    @Test void cornersAndDiagonal(){
        Quad q=new Quad(new Vertex(20,25,1),new Vertex(226,26,1),new Vertex(225,325,1),new Vertex(19,324,1));
        var tl=DisplayMapping.coordinates(q,20,25);
        var br=DisplayMapping.coordinates(q,225,325);
        var center=DisplayMapping.coordinates(q,122.5,175);
        assertEquals(0,tl.u(),1e-8); assertEquals(0,tl.v(),1e-8);
        assertEquals(1,br.u(),1e-8); assertEquals(1,br.v(),1e-8);
        assertEquals(.5,center.u(),1e-8); assertEquals(.5,center.v(),1e-8);
        assertNull(DisplayMapping.coordinates(q,13,160));
    }

    @Test void perspectiveInterpolatesReciprocalW(){
        Quad q=new Quad(new Vertex(0,0,1),new Vertex(100,0,.5),new Vertex(100,100,.5),new Vertex(0,100,1));
        var upper=DisplayMapping.coordinates(q,50,25);
        var lower=DisplayMapping.coordinates(q,50,75);
        assertEquals(1d/3,upper.u(),1e-8); assertEquals(1d/6,upper.v(),1e-8);
        assertEquals(1d/3,lower.u(),1e-8); assertEquals(2d/3,lower.v(),1e-8);
        assertNull(DisplayMapping.coordinates(q,50,101));
    }

    @Test void emptyProjectionDoesNotAcceptClicks(){
        var same=new Vertex(0,0,1);
        assertNull(DisplayMapping.coordinates(new Quad(same,same,same,same),0,0));
        assertNull(DisplayMapping.coordinates(null,0,0));
        assertNull(DisplayMapping.coordinates(new Quad(same,same,same,same),Double.NaN,0));
    }
}
