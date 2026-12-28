package com.ozara.plus.tv

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.R
import com.example.databinding.ActivityTvBinding
import com.ozara.plus.activities.MainActivity
import com.ozara.plus.audio.OzaraMiniAudioBarController

class TvActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTvBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTvBinding.inflate(layoutInflater)
        setContentView(binding.root)
        OzaraMiniAudioBarController.attach(this, binding.miniAudioPlayerBar)

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.tvFragmentContainer, TvFragment())
                .commit()
        }

        binding.tvBottomNavigation.selectedItemId = R.id.nav_tools
        binding.tvBottomNavigation.setOnItemSelectedListener { item ->
            if (item.itemId == R.id.nav_tools) {
                finish()
                return@setOnItemSelectedListener true
            }
            startActivity(Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_INITIAL_TAB, item.itemId)
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            })
            finish()
            true
        }
    }
}
