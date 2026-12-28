package com.menujpa.services;
import com.menujpa.entities.Alimento;
import com.menujpa.repositories.AlimentoRepository;
import com.menujpa.repositories.BaseRepository;
import com.menujpa.repositories.PedidoRepository;
import com.menujpa.repositories.RecetaRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
@Service
public class AlimentoServiceImpl extends BaseServiceImpl<Alimento, Long> implements AlimentoService {
    @Autowired private AlimentoRepository alimentoRepository;
    @Autowired private RecetaRepository recetaRepository;
    @Autowired private PedidoRepository pedidoRepository;
    public AlimentoServiceImpl(BaseRepository<Alimento, Long> baseRepository) { super(baseRepository); }
    @Override
    public boolean delete(Long id) throws Exception {
        if (recetaRepository.existsByAlimentosSeleccionadosId(id))
            throw new ReglaNegocioException("No se puede eliminar el alimento porque está usado en una o más recetas.");
        if (pedidoRepository.existsByAlimentosAdquiridosId(id))
            throw new ReglaNegocioException("No se puede eliminar el alimento porque tiene pedidos asociados.");
        return super.delete(id);
    }
}
