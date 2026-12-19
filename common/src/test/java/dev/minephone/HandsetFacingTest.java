package dev.minephone;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HandsetFacingTest {
    @Test void nearHudEdgesAndDuringRaiseTheFrontNormalAimsAtTheEye() {
        float[][] centers={{0,0,-.68f},{-.38f,-.21f,-.68f},{-.16f,-.04f,-.68f},
                {-.51f,-1.11f,-.68f},{.32f,.11f,-.68f},{-.68f,-.35f,-.68f}};
        for(float[] p:centers){
            var facing=HandsetFacing.towardsEye(p[0],p[1],p[2]);
            double norm=Math.sqrt(p[0]*p[0]+p[1]*p[1]+p[2]*p[2]);
            double cp=Math.cos(facing.pitch());
            // Yaw * pitch * local Z roll maps local +Z to this normal at any roll angle.
            assertEquals(-p[0]/norm,Math.sin(facing.yaw())*cp,1e-6);
            assertEquals(-p[1]/norm,-Math.sin(facing.pitch()),1e-6);
            assertEquals(-p[2]/norm,Math.cos(facing.yaw())*cp,1e-6);
        }
    }
}
